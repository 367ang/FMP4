import { useQuery, keepPreviousData } from '@tanstack/react-query';
import { Button, Card, DatePicker, Form, Input, Select, Space, Table, Typography } from 'antd';
import type { TableProps } from 'antd';
import dayjs, { type Dayjs } from 'dayjs';
import { useState } from 'react';
import { useSearchParams } from 'react-router-dom';

import { ApiError, httpClient } from '@/api/client';
import type { components } from '@/api/schema';
import ErrorAlert from '@/components/ErrorAlert';
import StatusTag from '@/components/StatusTag';
import ServerPagination from '@/components/server-list/ServerPagination';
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

const DATE_FORMAT = 'YYYY-MM-DD';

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

interface BatchFilterValues {
  interfaceCode?: string;
  status?: string;
  receivedRange?: [Dayjs, Dayjs];
}

interface TargetFilterValues {
  targetType?: string;
  accountingStatus?: string;
  bizNo?: string;
  sourceRecordKey?: string;
  accountingRange?: [Dayjs, Dayjs];
}

/**
 * 导入数据查看页（P3-W4-09 / issue #13）：批次列表（接收侧）与目标记录列表（目标侧）双区，
 * 筛选条件全部进 URL search params（刷新/分享可还原）；日期默认当月且跨度最多 31 天；
 * 批次行点击查看详情（行级状态、结构化 errorDetails、traceId）；目标行点击开穿透抽屉
 * （来源行原始报文、line_values、source_record_key、来源哈希、source_version、数据规则版本、
 * 处理历史时间线）。类型全部来自 OpenAPI 生成，金额仅格式化展示（穿透抽屉内 AmountText）。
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

  const handleBatchSearch = (values: BatchFilterValues) => {
    const range = values.receivedRange;
    const from = range?.[0]?.format(DATE_FORMAT) ?? receivedFrom;
    const to = range?.[1]?.format(DATE_FORMAT) ?? receivedTo;
    const err = validateDateRange(from, to);
    if (err) {
      return;
    }
    applyBatchParams({
      [KEY_B_IFACE]: values.interfaceCode?.trim() || null,
      [KEY_B_STATUS]: values.status || null,
      [KEY_RECEIVED_FROM]: from,
      [KEY_RECEIVED_TO]: to,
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

  const handleTargetSearch = (values: TargetFilterValues) => {
    const range = values.accountingRange;
    const from = range?.[0]?.format(DATE_FORMAT) ?? accountingFrom;
    const to = range?.[1]?.format(DATE_FORMAT) ?? accountingTo;
    const err = validateDateRange(from, to);
    if (err) {
      return;
    }
    applyTargetParams({
      [KEY_T_TYPE]: values.targetType || null,
      [KEY_T_STATUS]: values.accountingStatus || null,
      [KEY_T_BIZ_NO]: values.bizNo?.trim() || null,
      [KEY_T_KEY]: values.sourceRecordKey?.trim() || null,
      [KEY_ACCOUNTING_FROM]: from,
      [KEY_ACCOUNTING_TO]: to,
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
      <Form<BatchFilterValues>
        layout="inline"
        onFinish={handleBatchSearch}
        initialValues={{
          interfaceCode: bIface,
          status: bStatus || undefined,
          receivedRange: [dayjs(receivedFrom, DATE_FORMAT), dayjs(receivedTo, DATE_FORMAT)],
        }}
        style={{ rowGap: 8, marginBottom: 16 }}
      >
        <Form.Item label="接口" name="interfaceCode">
          <Select
            placeholder="全部接口"
            allowClear
            showSearch
            optionFilterProp="label"
            style={{ width: 200 }}
            options={(interfacesQuery.data?.list ?? []).map((item) => ({
              value: item.code ?? '',
              label: `${item.code ?? ''} ${item.name ?? ''}`,
            }))}
            loading={interfacesQuery.isLoading}
          />
        </Form.Item>
        <Form.Item label="批次状态" name="status">
          <Select placeholder="全部状态" allowClear style={{ width: 140 }} options={BATCH_STATUS_OPTIONS} />
        </Form.Item>
        <Form.Item
          label="接收日期"
          name="receivedRange"
          rules={[
            {
              validator: (_, value: [Dayjs, Dayjs] | undefined) => {
                if (!value || value.length !== 2) return Promise.resolve();
                const err = validateDateRange(value[0].format(DATE_FORMAT), value[1].format(DATE_FORMAT));
                return err ? Promise.reject(new Error(err)) : Promise.resolve();
              },
            },
          ]}
        >
          <DatePicker.RangePicker format={DATE_FORMAT} allowClear={false} />
        </Form.Item>
        <Form.Item>
          <Space>
            <Button type="primary" htmlType="submit" loading={batchesQuery.isFetching} aria-label="查询批次">
              查询
            </Button>
            <Button
              htmlType="button"
              onClick={handleBatchReset}
              disabled={batchesQuery.isFetching}
              aria-label="重置批次"
            >
              重置
            </Button>
          </Space>
        </Form.Item>
      </Form>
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
      <Form<TargetFilterValues>
        layout="inline"
        onFinish={handleTargetSearch}
        initialValues={{
          targetType: tType || undefined,
          accountingStatus: tStatus || undefined,
          bizNo: tBizNo,
          sourceRecordKey: tKey,
          accountingRange: [dayjs(accountingFrom, DATE_FORMAT), dayjs(accountingTo, DATE_FORMAT)],
        }}
        style={{ rowGap: 8, marginBottom: 16 }}
      >
        <Form.Item label="目标类型" name="targetType">
          <Select placeholder="全部类型" allowClear style={{ width: 180 }} options={TARGET_TYPE_OPTIONS} />
        </Form.Item>
        <Form.Item label="入账状态" name="accountingStatus">
          <Select placeholder="全部状态" allowClear style={{ width: 140 }} options={TARGET_STATUS_OPTIONS} />
        </Form.Item>
        <Form.Item label="业务单号" name="bizNo">
          <Input placeholder="精确匹配" allowClear style={{ width: 180 }} />
        </Form.Item>
        <Form.Item label="业务唯一键" name="sourceRecordKey">
          <Input placeholder="精确匹配" allowClear style={{ width: 220 }} />
        </Form.Item>
        <Form.Item
          label="会计日期"
          name="accountingRange"
          rules={[
            {
              validator: (_, value: [Dayjs, Dayjs] | undefined) => {
                if (!value || value.length !== 2) return Promise.resolve();
                const err = validateDateRange(value[0].format(DATE_FORMAT), value[1].format(DATE_FORMAT));
                return err ? Promise.reject(new Error(err)) : Promise.resolve();
              },
            },
          ]}
        >
          <DatePicker.RangePicker format={DATE_FORMAT} allowClear={false} />
        </Form.Item>
        <Form.Item>
          <Space>
            <Button type="primary" htmlType="submit" loading={targetRecordsQuery.isFetching} aria-label="查询目标记录">
              查询
            </Button>
            <Button
              htmlType="button"
              onClick={handleTargetReset}
              disabled={targetRecordsQuery.isFetching}
              aria-label="重置目标记录"
            >
              重置
            </Button>
          </Space>
        </Form.Item>
      </Form>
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
