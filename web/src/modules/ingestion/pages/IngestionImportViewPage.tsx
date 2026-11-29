import { useQuery, keepPreviousData } from '@tanstack/react-query';
import { Button, Card, Input, Select, Table, Typography } from 'antd';
import type { TableProps } from 'antd';
import { useEffect, useState } from 'react';
import { useSearchParams } from 'react-router-dom';

import { ApiError, httpClient } from '@/api/client';
import type { components } from '@/api/schema';
import ErrorAlert from '@/components/ErrorAlert';
import StatusTag from '@/components/StatusTag';
import { DayRangePicker, ListToolbar, ServerPagination } from '@/components/server-list';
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

function fetchBatches(params: {
  interfaceCode?: string;
  status?: string;
  receivedFrom?: string;
  receivedTo?: string;
  page?: number;
  pageSize?: number;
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

  const batchesQuery = useQuery({
    queryKey: ['ingestBatches', bIface, bStatus, receivedFrom, receivedTo, bPage, bPageSize],
    queryFn: () =>
      fetchBatches({
        interfaceCode: bIface || undefined,
        status: bStatus || undefined,
        receivedFrom,
        receivedTo,
        page: bPage,
        pageSize: bPageSize,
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
  const tPage = parsePageParam(searchParams, KEY_T_PAGE, 1);
  const tPageSize = parsePageParam(searchParams, KEY_T_PAGE_SIZE, 20);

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

  // 筛选草稿态：输入即时可编辑，点「查询」才落地进 URL（回到第 1 页）；URL 条件变化（重置等）时同步
  const [draftBIface, setDraftBIface] = useState(bIface);
  const [draftBStatus, setDraftBStatus] = useState(bStatus);
  useEffect(() => {
    setDraftBIface(bIface);
    setDraftBStatus(bStatus);
  }, [bIface, bStatus]);

  const [draftTType, setDraftTType] = useState(tType);
  const [draftTStatus, setDraftTStatus] = useState(tStatus);
  const [draftTBizNo, setDraftTBizNo] = useState(tBizNo);
  const [draftTKey, setDraftTKey] = useState(tKey);
  useEffect(() => {
    setDraftTType(tType);
    setDraftTStatus(tStatus);
    setDraftTBizNo(tBizNo);
    setDraftTKey(tKey);
  }, [tType, tStatus, tBizNo, tKey]);

  const handleBatchSearch = () => {
    applyBatchParams({
      [KEY_B_IFACE]: draftBIface.trim() || null,
      [KEY_B_STATUS]: draftBStatus || null,
      [KEY_B_PAGE]: null,
    });
  };

  const handleBatchReset = () => {
    applyBatchParams({
      [KEY_B_IFACE]: null,
      [KEY_B_STATUS]: null,
      [KEY_RECEIVED_FROM]: defaultFrom,
      [KEY_RECEIVED_TO]: defaultTo,
      [KEY_B_PAGE]: null,
    });
  };

  const handleTargetSearch = () => {
    applyTargetParams({
      [KEY_T_TYPE]: draftTType || null,
      [KEY_T_STATUS]: draftTStatus || null,
      [KEY_T_BIZ_NO]: draftTBizNo.trim() || null,
      [KEY_T_KEY]: draftTKey.trim() || null,
      [KEY_T_PAGE]: null,
    });
  };

  const handleTargetReset = () => {
    applyTargetParams({
      [KEY_T_TYPE]: null,
      [KEY_T_STATUS]: null,
      [KEY_T_BIZ_NO]: null,
      [KEY_T_KEY]: null,
      [KEY_ACCOUNTING_FROM]: defaultFrom,
      [KEY_ACCOUNTING_TO]: defaultTo,
      [KEY_T_PAGE]: null,
    });
  };

  const batchColumns: TableProps<BatchSummaryRow>['columns'] = [
    { title: '批次 ID', dataIndex: 'batchId', key: 'batchId', width: 90 },
    { title: '接口', dataIndex: 'interfaceCode', key: 'interfaceCode', width: 160, ellipsis: true },
    { title: '来源系统', dataIndex: 'sourceSystem', key: 'sourceSystem', width: 120, ellipsis: true },
    {
      title: '状态',
      dataIndex: 'status',
      key: 'status',
      width: 110,
      render: (value: string | undefined) => (value ? <StatusTag status={value} /> : '—'),
    },
    { title: '落库行数', dataIndex: 'lineCount', key: 'lineCount', width: 90 },
    {
      title: '错误摘要',
      dataIndex: 'errorMessage',
      key: 'errorMessage',
      ellipsis: true,
      render: (value: string | undefined) => value ?? '—',
    },
    { title: '接收时间', dataIndex: 'receivedAt', key: 'receivedAt', width: 170, ellipsis: true },
    {
      title: '操作',
      key: 'actions',
      width: 100,
      render: (_, row) => (
        <Button type="link" size="small" onClick={() => setDetailBatchId(row.batchId ?? null)}>
          查看详情
        </Button>
      ),
    },
  ];

  const targetColumns: TableProps<TargetRecordRow>['columns'] = [
    { title: '目标 ID', dataIndex: 'id', key: 'id', width: 90 },
    { title: '目标类型', dataIndex: 'targetType', key: 'targetType', width: 120 },
    { title: '业务单号', dataIndex: 'bizNo', key: 'bizNo', width: 180, ellipsis: true },
    { title: '会计日期', dataIndex: 'accountingDate', key: 'accountingDate', width: 110 },
    {
      title: '入账状态',
      dataIndex: 'accountingStatus',
      key: 'accountingStatus',
      width: 110,
      render: (value: string | undefined) => (value ? <StatusTag status={value} /> : '—'),
    },
    { title: '来源版本', dataIndex: 'sourceVersion', key: 'sourceVersion', width: 90 },
    { title: '业务唯一键', dataIndex: 'sourceRecordKey', key: 'sourceRecordKey', ellipsis: true },
    { title: '更新时间', dataIndex: 'updatedAt', key: 'updatedAt', width: 170, ellipsis: true },
    {
      title: '操作',
      key: 'actions',
      width: 100,
      render: (_, row) => (
        <Button type="link" size="small" onClick={() => setTraceTargetId(row.id ?? null)}>
          目标穿透
        </Button>
      ),
    },
  ];

  return (
    <Card>
      <Typography.Title level={4} style={{ fontSize: 20, fontWeight: 600, marginBottom: 16 }}>
        导入数据
      </Typography.Title>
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
      <Typography.Title level={5}>接收批次</Typography.Title>
      <ListToolbar onSearch={handleBatchSearch} onReset={handleBatchReset} loading={batchesQuery.isFetching}>
        <Select
          aria-label="接口"
          placeholder="全部接口"
          allowClear
          showSearch
          optionFilterProp="label"
          style={{ width: 200 }}
          value={draftBIface || undefined}
          onChange={(value) => setDraftBIface(value ?? '')}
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
          value={draftBStatus || undefined}
          onChange={(value) => setDraftBStatus(value ?? '')}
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
      <Table<BatchSummaryRow>
        size="small"
        rowKey={(row) => row.batchId ?? ''}
        columns={batchColumns}
        dataSource={batchesQuery.data?.list ?? []}
        loading={batchesQuery.isFetching}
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

      {/* 下半区：目标记录列表（目标侧） */}
      <Typography.Title level={5} style={{ marginTop: 32 }}>
        目标记录
      </Typography.Title>
      <ListToolbar onSearch={handleTargetSearch} onReset={handleTargetReset} loading={targetRecordsQuery.isFetching}>
        <Select
          aria-label="目标类型"
          placeholder="全部类型"
          allowClear
          style={{ width: 180 }}
          value={draftTType || undefined}
          onChange={(value) => setDraftTType(value ?? '')}
          options={TARGET_TYPE_OPTIONS}
        />
        <Select
          aria-label="入账状态"
          placeholder="全部状态"
          allowClear
          style={{ width: 140 }}
          value={draftTStatus || undefined}
          onChange={(value) => setDraftTStatus(value ?? '')}
          options={TARGET_STATUS_OPTIONS}
        />
        <Input
          aria-label="业务单号"
          placeholder="精确匹配"
          allowClear
          style={{ width: 180 }}
          value={draftTBizNo}
          onChange={(e) => setDraftTBizNo(e.target.value)}
        />
        <Input
          aria-label="业务唯一键"
          placeholder="精确匹配"
          allowClear
          style={{ width: 220 }}
          value={draftTKey}
          onChange={(e) => setDraftTKey(e.target.value)}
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
      <Table<TargetRecordRow>
        size="small"
        rowKey={(row) => row.id ?? ''}
        columns={targetColumns}
        dataSource={targetRecordsQuery.data?.list ?? []}
        loading={targetRecordsQuery.isFetching}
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
    </Card>
  );
}

export default IngestionImportViewPage;
