import { useQuery, keepPreviousData } from '@tanstack/react-query';
import { Input, Select, Table, Typography } from 'antd';
import type { TableProps } from 'antd';
import { useState } from 'react';
import { useSearchParams } from 'react-router-dom';

import { ApiError, httpClient } from '@/api/client';
import type { components } from '@/api/schema';
import ErrorAlert from '@/components/ErrorAlert';
import { RowAction, RowActions } from '@/components/RowAction';
import PageShell from '@/components/PageShell';
import Panel from '@/components/Panel';
import StatusTag from '@/components/StatusTag';
import {
  DayRangePicker,
  ListEmptyState,
  ListToolbar,
  ServerPagination,
  TableColumnSettings,
  useColumnSettings,
  useDraftFilters,
} from '@/components/server-list';
import { currentMonthRange, validateDateRange } from '@/components/server-list/queryParams';
import BatchDetailDrawer from '../components/BatchDetailDrawer';
import TargetTraceDrawer from '../components/TargetTraceDrawer';

/** 批次列表项（与后端 IngestBatchSummaryResponse 一致，生成类型） */
type BatchSummaryRow = components['schemas']['IngestBatchSummaryResponse'];
type BatchSummaryPage = components['schemas']['PageResponseIngestBatchSummaryResponse'];
/** 目标记录列表项（与后端 TargetRecordResponse 一致，生成类型） */
type TargetRecordRow = components['schemas']['TargetRecordResponse'];
type TargetRecordPage = components['schemas']['PageResponseTargetRecordResponse'];

/** 批次状态候选（ingest_request.status，对齐后端校验） */
const BATCH_STATUS_OPTIONS = [
  { value: 'VALIDATED', label: '已校验' },
  { value: 'REJECTED', label: '已拒绝' },
  { value: 'SYNCED', label: '已同步' },
  { value: 'SYNC_FAILED', label: '同步失败' },
];

/** 目标业务类型候选（一期仅支付订单） */
const TARGET_TYPE_OPTIONS = [{ value: 'PAY_ORDER', label: '支付订单（PAY_ORDER）' }];

/** 入账状态候选（accounting_status，对齐后端校验） */
const TARGET_STATUS_OPTIONS = [
  { value: 'NEW', label: '待生成' },
  { value: 'NO_POSTING', label: '无需记账' },
  { value: 'GENERATED', label: '已记账' },
  { value: 'GENERATED_ERROR', label: '生成失败' },
  { value: 'REV_GENERATED', label: '已红冲' },
];

/** URL 查询参数键（刷新/分享可还原，§4.2） */
const KEY_B_IFACE = 'bIface';
const KEY_B_STATUS = 'bStatus';
const KEY_B_PAGE = 'bPage';
const KEY_B_PAGE_SIZE = 'bPageSize';
const KEY_RECEIVED_FROM = 'receivedFrom';
const KEY_RECEIVED_TO = 'receivedTo';
const KEY_T_TYPE = 'tType';
const KEY_T_STATUS = 'tStatus';
const KEY_T_BIZ_NO = 'tBizNo';
const KEY_T_KEY = 'tKey';
const KEY_T_PAGE = 'tPage';
const KEY_T_PAGE_SIZE = 'tPageSize';
const KEY_ACCOUNTING_FROM = 'accountingDateFrom';
const KEY_ACCOUNTING_TO = 'accountingDateTo';
const KEY_B_SORT_FIELD = 'bSortField';
const KEY_B_SORT_ORDER = 'bSortOrder';
const KEY_T_SORT_FIELD = 'tSortField';
const KEY_T_SORT_ORDER = 'tSortOrder';

/** antd Table 排序方向（rc-table SortOrder 的表头激活子集） */
type AntdSortOrder = 'ascend' | 'descend';

/** 批次列表排序白名单（契约 GET /api/v1/ingestion/batches，ADR-0010；默认序 received_at desc 由后端兜底） */
type BatchSortField = 'interfaceCode' | 'status' | 'receivedAt';

const BATCH_SORT_FIELDS = new Set<string>(['interfaceCode', 'status', 'receivedAt']);

/** 目标记录排序白名单（契约 GET /api/v1/ingestion/target-records，ADR-0010；默认序会计日期倒序由后端兜底） */
type TargetSortField = 'accountingDate' | 'bizNo' | 'accountingStatus' | 'targetType' | 'sourceVersion' | 'updatedAt';

const TARGET_SORT_FIELDS = new Set<string>([
  'accountingDate',
  'bizNo',
  'accountingStatus',
  'targetType',
  'sourceVersion',
  'updatedAt',
]);

/** 批次列设置元数据（《规范》§8.4）：主标识列（批次 ID）与操作列不可隐藏；须与下方 columns 的列集合保持同步 */
const BATCH_COLUMN_META = [
  { key: 'batchId', title: '批次 ID', alwaysVisible: true },
  { key: 'interfaceCode', title: '接口' },
  { key: 'sourceSystem', title: '来源系统' },
  { key: 'status', title: '状态' },
  { key: 'lineCount', title: '落库行数' },
  { key: 'errorMessage', title: '错误摘要' },
  { key: 'receivedAt', title: '接收时间' },
  { key: 'actions', title: '操作', alwaysVisible: true },
] as const;

/** 目标记录列设置元数据（《规范》§8.4）：主标识列（目标 ID）与操作列不可隐藏；须与下方 columns 的列集合保持同步 */
const TARGET_COLUMN_META = [
  { key: 'id', title: '目标 ID', alwaysVisible: true },
  { key: 'targetType', title: '目标类型' },
  { key: 'bizNo', title: '业务单号' },
  { key: 'accountingDate', title: '会计日期' },
  { key: 'accountingStatus', title: '入账状态' },
  { key: 'sourceVersion', title: '来源版本' },
  { key: 'sourceRecordKey', title: '业务唯一键' },
  { key: 'updatedAt', title: '更新时间' },
  { key: 'actions', title: '操作', alwaysVisible: true },
] as const;

function fetchBatches(params: {
  interfaceCode?: string;
  status?: string;
  receivedFrom?: string;
  receivedTo?: string;
  page?: number;
  pageSize?: number;
  sortField?: BatchSortField;
  sortOrder?: 'asc' | 'desc';
}): Promise<BatchSummaryPage> {
  return httpClient.get<BatchSummaryPage>('/api/v1/ingestion/batches', { query: params });
}

function fetchTargetRecords(params: {
  targetType?: string;
  accountingStatus?: string;
  accountingDateFrom?: string;
  accountingDateTo?: string;
  bizNo?: string;
  sourceRecordKey?: string;
  page?: number;
  pageSize?: number;
  sortField?: TargetSortField;
  sortOrder?: 'asc' | 'desc';
}): Promise<TargetRecordPage> {
  return httpClient.get<TargetRecordPage>('/api/v1/ingestion/target-records', { query: params });
}

function fetchInterfaces(): Promise<components['schemas']['PageResponseInterfaceDefResponse']> {
  return httpClient.get<components['schemas']['PageResponseInterfaceDefResponse']>('/api/v1/interfaces', {
    query: { page: 1, pageSize: 200 },
  });
}

/** 解析正整数分页参数，非法回退默认值 */
function parsePageParam(search: URLSearchParams, key: string, fallback: number): number {
  const value = Number.parseInt(search.get(key) ?? '', 10);
  return Number.isFinite(value) && value > 0 ? value : fallback;
}

/** 归一化为 ApiError（保留统一错误体 code/details/traceId） */
function errorProps(error: unknown) {
  if (error instanceof ApiError) {
    return {
      code: error.code,
      message: error.message,
      details: error.details ?? undefined,
      traceId: error.traceId ?? undefined,
    };
  }
  return { message: error instanceof Error ? error.message : String(error) };
}

/**
 * 导入数据查看页（P3-W4-09 / issue #13；P5-07 统一交互 N5）：批次列表（接收侧）与目标记录列表
 * （目标侧）双区，各自接入 ListToolbar（查询/重置）+ DayRangePicker（默认整月、≤31 天），
 * 筛选条件全部进 URL search params（刷新/分享可还原；本页双区各持独立日期与分页参数，故沿用
 * 既有 URL 键而非 useUrlQueryState 单日期/单分页口径）；批次行点击查看详情（行级状态、
 * 结构化 errorDetails、traceId）；目标行点击开穿透抽屉（来源行原始报文、line_values、
 * source_record_key、来源哈希、source_version、数据规则版本、处理历史时间线）。
 * 类型全部来自 OpenAPI 生成，金额仅格式化展示（穿透抽屉内 AmountText）。
 */
function IngestionImportViewPage() {
  const [searchParams, setSearchParams] = useSearchParams();
  // 抽屉为临时交互态，不进 URL（刷新回到列表态）
  const [detailBatchId, setDetailBatchId] = useState<number | null>(null);
  const [traceTargetId, setTraceTargetId] = useState<number | null>(null);

  // ===== 批次区筛选（URL → 查询） =====
  const [defaultFrom, defaultTo] = currentMonthRange();
  const receivedFromRaw = searchParams.get(KEY_RECEIVED_FROM);
  const receivedToRaw = searchParams.get(KEY_RECEIVED_TO);
  // URL 缺失或非法/跨度超限时回退当月（防 URL 手工篡改成非法状态）
  const receivedRangeValid =
    receivedFromRaw !== null && receivedToRaw !== null && validateDateRange(receivedFromRaw, receivedToRaw) === null;
  const receivedFrom = receivedRangeValid ? receivedFromRaw : defaultFrom;
  const receivedTo = receivedRangeValid ? receivedToRaw : defaultTo;
  const bIface = searchParams.get(KEY_B_IFACE) ?? '';
  const bStatus = searchParams.get(KEY_B_STATUS) ?? '';
  const bPage = parsePageParam(searchParams, KEY_B_PAGE, 1);
  const bPageSize = parsePageParam(searchParams, KEY_B_PAGE_SIZE, 20);
  // 批次区排序状态进 URL（§8.3 / ADR-0010）：非法值视为未排序（页面只发白名单键，此处兜底脏 URL）
  const bSortFieldParam = searchParams.get(KEY_B_SORT_FIELD);
  const bSortField =
    bSortFieldParam && BATCH_SORT_FIELDS.has(bSortFieldParam) ? (bSortFieldParam as BatchSortField) : undefined;
  const bSortOrderParam = searchParams.get(KEY_B_SORT_ORDER);
  const bSortOrder = bSortOrderParam === 'asc' || bSortOrderParam === 'desc' ? bSortOrderParam : undefined;
  // 列设置偏好（§8.4）：双区各自 pageKey，localStorage 键 fmp4-cols.ingestion-batches / fmp4-cols.ingestion-target-records
  const batchColumnsSettings = useColumnSettings('ingestion-batches', BATCH_COLUMN_META);
  const targetColumnsSettings = useColumnSettings('ingestion-target-records', TARGET_COLUMN_META);
  // 空态两态判定（§8.6）：期间为维度必填项（恢复默认当月）不算筛选条件，仅业务条件计入
  const hasBatchFilter = bIface !== '' || bStatus !== '';

  const batchesQuery = useQuery({
    queryKey: ['ingestBatches', bIface, bStatus, receivedFrom, receivedTo, bPage, bPageSize, bSortField, bSortOrder],
    queryFn: () =>
      fetchBatches({
        interfaceCode: bIface || undefined,
        status: bStatus || undefined,
        receivedFrom,
        receivedTo,
        page: bPage,
        pageSize: bPageSize,
        sortField: bSortField,
        sortOrder: bSortOrder,
      }),
    placeholderData: keepPreviousData,
    throwOnError: () => false,
  });

  // ===== 目标区筛选（URL → 查询） =====
  const accountingFromRaw = searchParams.get(KEY_ACCOUNTING_FROM);
  const accountingToRaw = searchParams.get(KEY_ACCOUNTING_TO);
  const accountingRangeValid =
    accountingFromRaw !== null &&
    accountingToRaw !== null &&
    validateDateRange(accountingFromRaw, accountingToRaw) === null;
  const accountingFrom = accountingRangeValid ? accountingFromRaw : defaultFrom;
  const accountingTo = accountingRangeValid ? accountingToRaw : defaultTo;
  const tType = searchParams.get(KEY_T_TYPE) ?? '';
  const tStatus = searchParams.get(KEY_T_STATUS) ?? '';
  const tBizNo = searchParams.get(KEY_T_BIZ_NO) ?? '';
  const tKey = searchParams.get(KEY_T_KEY) ?? '';
  const hasTargetFilter = tType !== '' || tStatus !== '' || tBizNo !== '' || tKey !== '';
  const tPage = parsePageParam(searchParams, KEY_T_PAGE, 1);
  const tPageSize = parsePageParam(searchParams, KEY_T_PAGE_SIZE, 20);
  // 目标区排序状态进 URL（§8.3 / ADR-0010）：非法值视为未排序（页面只发白名单键，此处兜底脏 URL）
  const tSortFieldParam = searchParams.get(KEY_T_SORT_FIELD);
  const tSortField =
    tSortFieldParam && TARGET_SORT_FIELDS.has(tSortFieldParam) ? (tSortFieldParam as TargetSortField) : undefined;
  const tSortOrderParam = searchParams.get(KEY_T_SORT_ORDER);
  const tSortOrder = tSortOrderParam === 'asc' || tSortOrderParam === 'desc' ? tSortOrderParam : undefined;

  const targetRecordsQuery = useQuery({
    queryKey: [
      'targetRecords',
      tType,
      tStatus,
      accountingFrom,
      accountingTo,
      tBizNo,
      tKey,
      tPage,
      tPageSize,
      tSortField,
      tSortOrder,
    ],
    queryFn: () =>
      fetchTargetRecords({
        targetType: tType || undefined,
        accountingStatus: tStatus || undefined,
        accountingDateFrom: accountingFrom,
        accountingDateTo: accountingTo,
        bizNo: tBizNo || undefined,
        sourceRecordKey: tKey || undefined,
        page: tPage,
        pageSize: tPageSize,
        sortField: tSortField,
        sortOrder: tSortOrder,
      }),
    placeholderData: keepPreviousData,
    throwOnError: () => false,
  });

  // 接口候选（批次筛选下拉）
  const interfacesQuery = useQuery({
    queryKey: ['ingestionInterfaceOptions'],
    queryFn: fetchInterfaces,
    staleTime: 60_000,
  });

  /** 批次区查询/翻页 → 写 URL（保留目标区条件） */
  const applyBatchParams = (patch: Record<string, string | null>) => {
    const next = new URLSearchParams(searchParams);
    for (const [key, value] of Object.entries(patch)) {
      if (value === null || value === '') next.delete(key);
      else next.set(key, value);
    }
    setSearchParams(next);
  };

  const applyTargetParams = applyBatchParams;

  // 草稿态筛选（双区各一实例，共用草稿同步口径；URL 键保持双区独立）
  // 批次区重置口径（§8.3 D-R1，带期间页面口径 A）：清空业务条件 + 期间恢复默认当月 + 页码归 1 + 自动查询
  const handleBatchReset = () => {
    applyBatchParams({
      [KEY_B_IFACE]: null,
      [KEY_B_STATUS]: null,
      [KEY_RECEIVED_FROM]: defaultFrom,
      [KEY_RECEIVED_TO]: defaultTo,
      [KEY_B_PAGE]: null,
      [KEY_B_SORT_FIELD]: null,
      [KEY_B_SORT_ORDER]: null,
    });
  };

  const batchFilters = useDraftFilters(
    [KEY_B_IFACE, KEY_B_STATUS],
    { [KEY_B_IFACE]: bIface, [KEY_B_STATUS]: bStatus },
    (extras) => applyBatchParams({ ...extras, [KEY_B_PAGE]: null }),
    handleBatchReset,
  );

  // 目标区重置口径（§8.3 D-R1，带期间页面口径 A）：清空业务条件 + 期间恢复默认当月 + 页码归 1 + 自动查询
  const handleTargetReset = () => {
    applyTargetParams({
      [KEY_T_TYPE]: null,
      [KEY_T_STATUS]: null,
      [KEY_T_BIZ_NO]: null,
      [KEY_T_KEY]: null,
      [KEY_ACCOUNTING_FROM]: defaultFrom,
      [KEY_ACCOUNTING_TO]: defaultTo,
      [KEY_T_PAGE]: null,
      [KEY_T_SORT_FIELD]: null,
      [KEY_T_SORT_ORDER]: null,
    });
  };

  const targetFilters = useDraftFilters(
    [KEY_T_TYPE, KEY_T_STATUS, KEY_T_BIZ_NO, KEY_T_KEY],
    { [KEY_T_TYPE]: tType, [KEY_T_STATUS]: tStatus, [KEY_T_BIZ_NO]: tBizNo, [KEY_T_KEY]: tKey },
    (extras) => applyTargetParams({ ...extras, [KEY_T_PAGE]: null }),
    handleTargetReset,
  );

  /** 批次白名单列的排序三态配置（§8.4 / ADR-0010）：受控 sortOrder 由 URL 反推；全空 = 后端默认序 received_at desc */
  const batchSortProps = (field: BatchSortField) => ({
    sorter: true as const,
    sortDirections: ['ascend', 'descend'] as AntdSortOrder[],
    sortOrder: (bSortField === field ? (bSortOrder === 'desc' ? 'descend' : 'ascend') : null) as AntdSortOrder | null,
  });

  const handleBatchTableChange: TableProps<BatchSummaryRow>['onChange'] = (pagination, filters, sorter) => {
    // 排序三态写入 URL（§8.4 / ADR-0010）：ascend→asc、descend→desc、取消→清两参；排序变更页码归 1（§8.7）
    void pagination;
    void filters;
    const active = Array.isArray(sorter) ? sorter[0] : sorter;
    const field =
      typeof active?.field === 'string' && BATCH_SORT_FIELDS.has(active.field) ? active.field : undefined;
    if (field && active?.order === 'ascend') {
      applyBatchParams({ [KEY_B_SORT_FIELD]: field, [KEY_B_SORT_ORDER]: 'asc', [KEY_B_PAGE]: null });
    } else if (field && active?.order === 'descend') {
      applyBatchParams({ [KEY_B_SORT_FIELD]: field, [KEY_B_SORT_ORDER]: 'desc', [KEY_B_PAGE]: null });
    } else {
      applyBatchParams({ [KEY_B_SORT_FIELD]: null, [KEY_B_SORT_ORDER]: null, [KEY_B_PAGE]: null });
    }
  };

  /** 目标记录白名单列的排序三态配置（§8.4 / ADR-0010）：受控 sortOrder 由 URL 反推；全空 = 后端默认序会计日期倒序 */
  const targetSortProps = (field: TargetSortField) => ({
    sorter: true as const,
    sortDirections: ['ascend', 'descend'] as AntdSortOrder[],
    sortOrder: (tSortField === field ? (tSortOrder === 'desc' ? 'descend' : 'ascend') : null) as AntdSortOrder | null,
  });

  const handleTargetTableChange: TableProps<TargetRecordRow>['onChange'] = (pagination, filters, sorter) => {
    // 排序三态写入 URL（§8.4 / ADR-0010）：ascend→asc、descend→desc、取消→清两参；排序变更页码归 1（§8.7）
    void pagination;
    void filters;
    const active = Array.isArray(sorter) ? sorter[0] : sorter;
    const field =
      typeof active?.field === 'string' && TARGET_SORT_FIELDS.has(active.field) ? active.field : undefined;
    if (field && active?.order === 'ascend') {
      applyTargetParams({ [KEY_T_SORT_FIELD]: field, [KEY_T_SORT_ORDER]: 'asc', [KEY_T_PAGE]: null });
    } else if (field && active?.order === 'descend') {
      applyTargetParams({ [KEY_T_SORT_FIELD]: field, [KEY_T_SORT_ORDER]: 'desc', [KEY_T_PAGE]: null });
    } else {
      applyTargetParams({ [KEY_T_SORT_FIELD]: null, [KEY_T_SORT_ORDER]: null, [KEY_T_PAGE]: null });
    }
  };

  const batchColumns: TableProps<BatchSummaryRow>['columns'] = [
    { title: '批次 ID', dataIndex: 'batchId', key: 'batchId', width: 90 },
    {
      title: '接口',
      dataIndex: 'interfaceCode',
      key: 'interfaceCode',
      width: 160,
      ...batchSortProps('interfaceCode'),
      // 编码类一键复制 + 长文本截断（§8.4）：Typography.Text 取代裸 column.ellipsis
      render: (value: string | undefined) =>
        value ? (
          <Typography.Text copyable ellipsis={{ tooltip: true }} style={{ maxWidth: '100%' }}>
            {value}
          </Typography.Text>
        ) : (
          '—'
        ),
    },
    {
      title: '来源系统',
      dataIndex: 'sourceSystem',
      key: 'sourceSystem',
      width: 120,
      render: (value: string | undefined) =>
        value ? (
          <Typography.Text ellipsis={{ tooltip: true }} style={{ maxWidth: '100%' }}>
            {value}
          </Typography.Text>
        ) : (
          '—'
        ),
    },
    {
      title: '状态',
      dataIndex: 'status',
      key: 'status',
      width: 110,
      // 状态列居中对齐（§8.4）
      align: 'center',
      ...batchSortProps('status'),
      render: (value: string | undefined) => (value ? <StatusTag status={value} /> : '—'),
    },
    { title: '落库行数', dataIndex: 'lineCount', key: 'lineCount', width: 90 },
    {
      title: '错误摘要',
      dataIndex: 'errorMessage',
      key: 'errorMessage',
      // 长文本单行截断 + 悬浮 Tooltip（§8.4）：Typography.Text ellipsis 取代裸 column.ellipsis
      render: (value: string | undefined) =>
        value ? (
          <Typography.Text ellipsis={{ tooltip: true }} style={{ maxWidth: '100%' }}>
            {value}
          </Typography.Text>
        ) : (
          '—'
        ),
    },
    { title: '接收时间', dataIndex: 'receivedAt', key: 'receivedAt', width: 170, ...batchSortProps('receivedAt') },
    {
      // 列设置齿轮置于操作列表头内居右（§8.4，2026-12-13 用户验收修订）：偏好持久化 fmp4-cols.ingestion-batches
      title: (
        <span className="fmp4-col-head-actions">
          操作
          <TableColumnSettings
            options={BATCH_COLUMN_META}
            hiddenKeys={batchColumnsSettings.hiddenKeys}
            onToggle={batchColumnsSettings.toggleColumn}
            onResetToDefault={batchColumnsSettings.resetToDefault}
          />
        </span>
      ),
      key: 'actions',
      // 操作列固定右侧（§8.4），配合 scroll.x
      fixed: 'right',
      width: 100,
      render: (_, row) => (
        <RowActions>
          <RowAction onClick={() => setDetailBatchId(row.batchId ?? null)}>
            查看详情
          </RowAction>
        </RowActions>
      ),
    },
  ];

  // 列设置过滤（§8.4）：以 hiddenKeys 过滤传入 Table 的 columns
  const batchTableColumns = batchColumns.filter((c) => !batchColumnsSettings.hiddenKeys.has(String(c.key)));

  const targetColumns: TableProps<TargetRecordRow>['columns'] = [
    { title: '目标 ID', dataIndex: 'id', key: 'id', width: 90 },
    { title: '目标类型', dataIndex: 'targetType', key: 'targetType', width: 120, ...targetSortProps('targetType') },
    {
      title: '业务单号',
      dataIndex: 'bizNo',
      key: 'bizNo',
      width: 180,
      ...targetSortProps('bizNo'),
      // 编码类一键复制 + 长文本截断（§8.4）
      render: (value: string | undefined) =>
        value ? (
          <Typography.Text copyable ellipsis={{ tooltip: true }} style={{ maxWidth: '100%' }}>
            {value}
          </Typography.Text>
        ) : (
          '—'
        ),
    },
    {
      title: '会计日期',
      dataIndex: 'accountingDate',
      key: 'accountingDate',
      width: 110,
      ...targetSortProps('accountingDate'),
    },
    {
      title: '入账状态',
      dataIndex: 'accountingStatus',
      key: 'accountingStatus',
      width: 110,
      // 状态列居中对齐（§8.4）
      align: 'center',
      ...targetSortProps('accountingStatus'),
      render: (value: string | undefined) => (value ? <StatusTag status={value} /> : '—'),
    },
    { title: '来源版本', dataIndex: 'sourceVersion', key: 'sourceVersion', width: 90, ...targetSortProps('sourceVersion') },
    {
      title: '业务唯一键',
      dataIndex: 'sourceRecordKey',
      key: 'sourceRecordKey',
      // 编码类一键复制 + 长文本截断（§8.4）
      render: (value: string | undefined) =>
        value ? (
          <Typography.Text copyable ellipsis={{ tooltip: true }} style={{ maxWidth: '100%' }}>
            {value}
          </Typography.Text>
        ) : (
          '—'
        ),
    },
    {
      title: '更新时间',
      dataIndex: 'updatedAt',
      key: 'updatedAt',
      width: 170,
      ...targetSortProps('updatedAt'),
      render: (value: string | undefined) => value ?? '—',
    },
    {
      // 列设置齿轮置于操作列表头内居右（§8.4，2026-12-13 用户验收修订）：偏好持久化 fmp4-cols.ingestion-target-records
      title: (
        <span className="fmp4-col-head-actions">
          操作
          <TableColumnSettings
            options={TARGET_COLUMN_META}
            hiddenKeys={targetColumnsSettings.hiddenKeys}
            onToggle={targetColumnsSettings.toggleColumn}
            onResetToDefault={targetColumnsSettings.resetToDefault}
          />
        </span>
      ),
      key: 'actions',
      // 操作列固定右侧（§8.4），配合 scroll.x
      fixed: 'right',
      width: 100,
      render: (_, row) => (
        <RowActions>
          <RowAction onClick={() => setTraceTargetId(row.id ?? null)}>
            目标穿透
          </RowAction>
        </RowActions>
      ),
    },
  ];
  // 列设置过滤（§8.4）：目标记录排序白名单见 TARGET_SORT_FIELDS（ADR-0010）
  const targetTableColumns = targetColumns.filter((c) => !targetColumnsSettings.hiddenKeys.has(String(c.key)));

  return (
    <PageShell
      title="导入数据"
      description="接收批次与目标记录双区查看；批次/目标记录可穿透到原始报文、哈希、规则版本与处理历史。"
      // 固定可视区（§8.4 增补）：页面占满视口剩余高度，表格体在面板内滚动
      fill
    >
      {(batchesQuery.isError || targetRecordsQuery.isError) && (
        <div style={{ marginBottom: 16 }}>
          {batchesQuery.isError && (
            <div style={{ marginBottom: 8 }}>
              <ErrorAlert {...errorProps(batchesQuery.error)} />
            </div>
          )}
          {targetRecordsQuery.isError && <ErrorAlert {...errorProps(targetRecordsQuery.error)} />}
        </div>
      )}

      {/* 上半区：批次列表（接收侧） */}
      <div className="fmp4-section">
        <h2 className="fmp4-section-title">接收批次</h2>
        <ListToolbar
        onSearch={() => batchFilters.search()}
        onReset={batchFilters.reset}
        loading={batchesQuery.isFetching}
      >
        <Select
          aria-label="接口"
          placeholder="全部接口"
          allowClear
          showSearch
          optionFilterProp="label"
          style={{ width: 200 }}
          value={batchFilters.drafts[KEY_B_IFACE] || undefined}
          onChange={(value) => batchFilters.setDraft(KEY_B_IFACE, value ?? '')}
          options={(interfacesQuery.data?.list ?? []).map((item) => ({
            value: item.code ?? '',
            label: `${item.code ?? ''} ${item.name ?? ''}`,
          }))}
          loading={interfacesQuery.isLoading}
        />
        <Select
          aria-label="批次状态"
          placeholder="全部状态"
          allowClear
          style={{ width: 140 }}
          value={batchFilters.drafts[KEY_B_STATUS] || undefined}
          onChange={(value) => batchFilters.setDraft(KEY_B_STATUS, value ?? '')}
          options={BATCH_STATUS_OPTIONS}
        />
        <DayRangePicker
          value={[receivedFrom, receivedTo]}
          onChange={([from, to]) =>
            applyBatchParams({
              [KEY_RECEIVED_FROM]: from,
              [KEY_RECEIVED_TO]: to,
              [KEY_B_PAGE]: null,
            })
          }
        />
        </ListToolbar>
        <Panel>
          <Table<BatchSummaryRow>
            size="small"
            rowKey={(row) => row.batchId ?? ''}
            columns={batchTableColumns}
            dataSource={batchesQuery.data?.list ?? []}
            loading={batchesQuery.isFetching}
            scroll={
              // 固定可视区（§8.4 增补）：scroll.y 仅用于触发 rc-table 固定表头模式，
              // 表格体实际高度由 skin `.fmp4-page-shell--fill` 的 flex 链接管
              { x: 1200, y: 240 }
            }
            onChange={handleBatchTableChange}
            locale={{
              // 空态两态（§8.6）：URL 存在任一业务筛选条件且结果空 → no-result；无条件且空 → no-data
              // （批次来自上游推送，本页无新建入口，no-data 不加引导动作）
              emptyText: hasBatchFilter ? (
                <ListEmptyState type="no-result" onReset={batchFilters.reset} />
              ) : (
                <ListEmptyState type="no-data" />
              ),
            }}
            pagination={false}
          />
          <ServerPagination
            page={bPage}
            pageSize={bPageSize}
            total={batchesQuery.data?.total ?? 0}
            onChange={(nextPage, nextPageSize) => {
              applyBatchParams({
                [KEY_B_PAGE]: nextPage > 1 ? String(nextPage) : null,
                [KEY_B_PAGE_SIZE]: nextPageSize !== 20 ? String(nextPageSize) : null,
              });
            }}
          />
        </Panel>
      </div>

      {/* 下半区：目标记录列表（目标侧） */}
      <div className="fmp4-section">
        <h2 className="fmp4-section-title">目标记录</h2>
        <ListToolbar
        onSearch={() =>
          targetFilters.search({
            [KEY_T_BIZ_NO]: (targetFilters.drafts[KEY_T_BIZ_NO] ?? '').trim() || null,
            [KEY_T_KEY]: (targetFilters.drafts[KEY_T_KEY] ?? '').trim() || null,
          })
        }
        onReset={targetFilters.reset}
        loading={targetRecordsQuery.isFetching}
      >
        <Select
          aria-label="目标类型"
          placeholder="全部类型"
          allowClear
          style={{ width: 180 }}
          value={targetFilters.drafts[KEY_T_TYPE] || undefined}
          onChange={(value) => targetFilters.setDraft(KEY_T_TYPE, value ?? '')}
          options={TARGET_TYPE_OPTIONS}
        />
        <Select
          aria-label="入账状态"
          placeholder="全部状态"
          allowClear
          style={{ width: 140 }}
          value={targetFilters.drafts[KEY_T_STATUS] || undefined}
          onChange={(value) => targetFilters.setDraft(KEY_T_STATUS, value ?? '')}
          options={TARGET_STATUS_OPTIONS}
        />
        <Input
          aria-label="业务单号"
          placeholder="精确匹配"
          allowClear
          style={{ width: 180 }}
          value={targetFilters.drafts[KEY_T_BIZ_NO] ?? ''}
          onChange={(e) => targetFilters.setDraft(KEY_T_BIZ_NO, e.target.value)}
        />
        <Input
          aria-label="业务唯一键"
          placeholder="精确匹配"
          allowClear
          style={{ width: 220 }}
          value={targetFilters.drafts[KEY_T_KEY] ?? ''}
          onChange={(e) => targetFilters.setDraft(KEY_T_KEY, e.target.value)}
        />
        <DayRangePicker
          value={[accountingFrom, accountingTo]}
          onChange={([from, to]) =>
            applyTargetParams({
              [KEY_ACCOUNTING_FROM]: from,
              [KEY_ACCOUNTING_TO]: to,
              [KEY_T_PAGE]: null,
            })
          }
        />
        </ListToolbar>
        <Panel>
          <Table<TargetRecordRow>
            size="small"
            rowKey={(row) => row.id ?? ''}
            columns={targetTableColumns}
            dataSource={targetRecordsQuery.data?.list ?? []}
            loading={targetRecordsQuery.isFetching}
            scroll={
              // 固定可视区（§8.4 增补）：scroll.y 仅用于触发 rc-table 固定表头模式，
              // 表格体实际高度由 skin `.fmp4-page-shell--fill` 的 flex 链接管
              { x: 1250, y: 240 }
            }
            onChange={handleTargetTableChange}
            locale={{
              // 空态两态（§8.6）：URL 存在任一业务筛选条件且结果空 → no-result；无条件且空 → no-data
              // （目标记录由数据引擎同步生成，本页无新建入口，no-data 不加引导动作）
              emptyText: hasTargetFilter ? (
                <ListEmptyState type="no-result" onReset={targetFilters.reset} />
              ) : (
                <ListEmptyState type="no-data" />
              ),
            }}
            pagination={false}
          />
          <ServerPagination
            page={tPage}
            pageSize={tPageSize}
            total={targetRecordsQuery.data?.total ?? 0}
            onChange={(nextPage, nextPageSize) => {
              applyTargetParams({
                [KEY_T_PAGE]: nextPage > 1 ? String(nextPage) : null,
                [KEY_T_PAGE_SIZE]: nextPageSize !== 20 ? String(nextPageSize) : null,
              });
            }}
          />
        </Panel>
      </div>

      {/* 批次详情抽屉：行级状态 + 结构化 errorDetails + traceId */}
      <BatchDetailDrawer
        batchId={detailBatchId ?? undefined}
        open={detailBatchId !== null}
        onClose={() => setDetailBatchId(null)}
      />

      {/* 目标穿透抽屉：来源行原始报文/哈希/规则版本/处理历史 */}
      <TargetTraceDrawer
        targetId={traceTargetId ?? undefined}
        open={traceTargetId !== null}
        onClose={() => setTraceTargetId(null)}
      />
    </PageShell>
  );
}

export default IngestionImportViewPage;
