import { useQuery, keepPreviousData } from '@tanstack/react-query';
import { Button, Card, Input, Select, Table, Typography } from 'antd';
import type { TableProps } from 'antd';
import { useEffect, useState } from 'react';

import { httpClient } from '@/api/client';
import ErrorAlert from '@/components/ErrorAlert';
import { DayRangePicker, ListToolbar, ServerPagination, useUrlQueryState } from '@/components/server-list';
import StatusTag from '@/components/StatusTag';
import { useExport } from '@/components/export/useExport';
import type { components } from '@/api/schema.d.ts';
import EventRecordDrawer from '../components/EventRecordDrawer';

/**
 * 事件账务页（P4·12FE；P5-07 统一交互 N5）：ListToolbar（查询/重置/导出）+ DayRangePicker +
 * useUrlQueryState 日模式——按事件 + 日期范围（默认整月、跨度最多 31 天）+ 状态/bizNo 过滤目标记录
 * （筛选进 URL search params、服务端分页）；重置清空条件并恢复整月默认；remark 完整随行展示；
 * 导出与在线查询同一组筛选参数；行打开记录抽屉——处理历史、批次运行态（走 StatusTag 字典）、
 * 原单穿透至接口行；冲销/回滚入口占位（创建/回滚经执行批，P4-06 已交付执行批页）。
 */
type RecordRow = components['schemas']['EventRecordListResponse'];

const EXTRA_KEYS = ['eventId', 'status', 'bizNo'] as const;

function EventAccountingPage() {
  const { state, setConditions, setPagination, reset } = useUrlQueryState({ extraKeys: EXTRA_KEYS });
  const eventIdParam = state.extras.eventId ?? '';
  const eventId = /^\d+$/.test(eventIdParam) ? Number(eventIdParam) : undefined;
  const status = state.extras.status ?? '';
  const bizNo = state.extras.bizNo ?? '';

  // 筛选草稿态：输入即时可编辑，点「查询」才落地进 URL（回到第 1 页）；URL 条件变化（重置等）时同步
  const [draftStatus, setDraftStatus] = useState(status);
  const [draftBizNo, setDraftBizNo] = useState(bizNo);
  useEffect(() => {
    setDraftStatus(status);
    setDraftBizNo(bizNo);
  }, [status, bizNo]);

  const [detailRecordId, setDetailRecordId] = useState<number | undefined>(undefined);
  const { exporting, error: exportError, exportFile, clearError } = useExport();

  const eventsQuery = useQuery({
    queryKey: ['accountingEvents', 'event-accounting-options'],
    queryFn: () =>
      httpClient.get<components['schemas']['PageResponseAccountingEventResponse']>('/api/v1/accounting-events', {
        query: { page: 1, pageSize: 200 },
      }),
    staleTime: 5 * 60_000,
  });

  const listQuery = useQuery({
    queryKey: ['eventRecords', eventId, state.dateFrom, state.dateTo, status, bizNo, state.page, state.pageSize],
    queryFn: () =>
      httpClient.get<components['schemas']['PageResponseEventRecordListResponse']>(
        `/api/v1/accounting-events/${eventId}/records`,
        {
          query: { dateFrom: state.dateFrom, dateTo: state.dateTo, status: status || undefined, bizNo: bizNo || undefined, page: state.page, pageSize: state.pageSize },
        },
      ),
    enabled: eventId != null,
    placeholderData: keepPreviousData,
  });

  const handleSearch = () => {
    setConditions({ extras: { status: draftStatus || null, bizNo: draftBizNo.trim() || null } });
  };

  const handleEventChange = (value?: number) => {
    setConditions({ extras: { eventId: value != null ? String(value) : null } });
  };

  // 导出参数 = 当前 URL 筛选条件（与列表查询同口径；后端先 COUNT 校验上限再流式写出）
  const handleExport = () => {
    if (eventId == null) return;
    const query = new URLSearchParams({ dateFrom: state.dateFrom, dateTo: state.dateTo });
    if (status) query.set('status', status);
    if (bizNo) query.set('bizNo', bizNo);
    void exportFile(`/api/v1/accounting-events/${eventId}/records/export?${query.toString()}`, '事件账务导出.xlsx');
  };

  const columns: TableProps<RecordRow>['columns'] = [
    { title: '业务单号', dataIndex: 'biz_no', key: 'biz_no', width: 180 },
    { title: '会计日期', dataIndex: 'accounting_date', key: 'accounting_date', width: 110 },
    {
      title: '账务状态',
      dataIndex: 'accounting_status',
      key: 'accounting_status',
      width: 110,
      render: (v: string) => <StatusTag status={v} />,
    },
    {
      title: '冲销状态',
      dataIndex: 'reversal_status',
      key: 'reversal_status',
      width: 100,
      render: (v: string | null) => <StatusTag status={v ?? ''} kind="reversal" />,
    },
    {
      title: 'remark（完整）',
      dataIndex: 'remark',
      key: 'remark',
      render: (v: string | null) => (
        <Typography.Paragraph style={{ marginBottom: 0, whiteSpace: 'pre-wrap' }}>
          {v == null ? '—' : v}
        </Typography.Paragraph>
      ),
    },
    {
      title: '操作',
      key: 'actions',
      width: 110,
      render: (_, row) => (
        <Button type="link" size="small" style={{ paddingInline: 0 }} onClick={() => setDetailRecordId(Number(row.id))}>
          详情与历史
        </Button>
      ),
    },
  ];

  return (
    <Card>
      <Typography.Title level={4} style={{ fontSize: 20, fontWeight: 600, marginBottom: 16 }}>
        事件账务
      </Typography.Title>
      <ListToolbar
        onSearch={handleSearch}
        onReset={reset}
        onExport={eventId != null ? handleExport : undefined}
        loading={listQuery.isFetching}
        exporting={exporting}
      >
        <Select
          showSearch
          optionFilterProp="label"
          placeholder="选择会计事件"
          style={{ width: 240 }}
          value={eventId}
          loading={eventsQuery.isLoading}
          onChange={handleEventChange}
          options={(eventsQuery.data?.list ?? []).map((event) => ({
            value: event.id as number,
            label: `${event.code ?? ''} ${event.name ?? ''}`,
          }))}
        />
        <DayRangePicker value={[state.dateFrom, state.dateTo]} onChange={([dateFrom, dateTo]) => setConditions({ dateFrom, dateTo })} />
        <Select
          aria-label="账务状态"
          allowClear
          placeholder="全部"
          style={{ width: 130 }}
          value={draftStatus || undefined}
          onChange={(v) => setDraftStatus(v ?? '')}
          options={[
            { value: 'NEW', label: '待生成' },
            { value: 'GENERATED', label: '已记账' },
            { value: 'GENERATED_ERROR', label: '生成失败' },
            { value: 'REV_GENERATED', label: '已红冲' },
            { value: 'NO_POSTING', label: '无需记账' },
          ]}
        />
        <Input
          aria-label="业务单号"
          placeholder="精确匹配"
          allowClear
          style={{ width: 180 }}
          value={draftBizNo}
          onChange={(e) => setDraftBizNo(e.target.value)}
        />
      </ListToolbar>
      <Typography.Paragraph type="secondary" style={{ marginBottom: 8 }}>
        查询日期跨度最多 31 天（§4.2）；remark 完整展示；处理历史与原单穿透见记录详情。创建/回滚入口经执行批页（P4-06）。
      </Typography.Paragraph>
      {exportError && (
        <div style={{ marginBottom: 8 }}>
          <ErrorAlert
            code={exportError.code}
            message={exportError.message}
            details={exportError.details ?? undefined}
            traceId={exportError.traceId ?? undefined}
            closable
            onClose={clearError}
          />
        </div>
      )}
      {eventId == null ? (
        <Typography.Text type="secondary">请先选择会计事件。</Typography.Text>
      ) : (
        <>
          <Table<RecordRow>
            size="small"
            rowKey={(row) => String(row.id)}
            columns={columns}
            dataSource={listQuery.data?.list ?? []}
            loading={listQuery.isFetching}
            pagination={false}
            locale={{ emptyText: '暂无账务记录' }}
          />
          <ServerPagination page={state.page} pageSize={state.pageSize} total={listQuery.data?.total ?? 0} onChange={(page, pageSize) => setPagination({ page, pageSize })} />
        </>
      )}

      <EventRecordDrawer
        eventId={eventId}
        recordId={detailRecordId}
        onClose={() => setDetailRecordId(undefined)}
      />
    </Card>
  );
}

export default EventAccountingPage;
