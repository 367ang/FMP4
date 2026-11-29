import { useQuery, keepPreviousData } from '@tanstack/react-query';
import { Button, Card, DatePicker, Form, Input, Select, Table, Typography } from 'antd';
import type { TableProps } from 'antd';
import dayjs from 'dayjs';
import { useState } from 'react';
import { useSearchParams } from 'react-router-dom';

import { httpClient } from '@/api/client';
import ErrorAlert from '@/components/ErrorAlert';
import ServerPagination from '@/components/server-list/ServerPagination';
import { parsePagination } from '@/components/server-list/queryParams';
import StatusTag from '@/components/StatusTag';
import { useExport } from '@/components/export/useExport';
import type { components } from '@/api/schema.d.ts';
import EventRecordDrawer from '../components/EventRecordDrawer';

/**
 * 事件账务页（P4·12FE；P5-06 类型由 OpenAPI 生成 + 导出按钮）：按事件 + 日期范围（默认当月、
 * 跨度最多 31 天）+ 状态/bizNo 过滤目标记录（筛选进 URL search params、服务端分页）；
 * remark 完整随行展示；导出与在线查询同一组筛选参数；行打开记录抽屉——处理历史、
 * 批次运行态、原单穿透至接口行；冲销/回滚入口占位（创建/回滚经执行批，P4-06 已交付执行批页）。
 */
type RecordRow = components['schemas']['EventRecordListResponse'];

function EventAccountingPage() {
  const [searchParams, setSearchParams] = useSearchParams();
  const eventIdParam = searchParams.get('eventId') ?? '';
  const eventId = /^\d+$/.test(eventIdParam) ? Number(eventIdParam) : undefined;
  const dateFrom = searchParams.get('dateFrom') ?? dayjs().startOf('month').format('YYYY-MM-DD');
  const dateTo = searchParams.get('dateTo') ?? dayjs().format('YYYY-MM-DD');
  const status = searchParams.get('status') ?? '';
  const bizNo = searchParams.get('bizNo') ?? '';
  const { page, pageSize } = parsePagination(searchParams);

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
    queryKey: ['eventRecords', eventId, dateFrom, dateTo, status, bizNo, page, pageSize],
    queryFn: () =>
      httpClient.get<components['schemas']['PageResponseEventRecordListResponse']>(
        `/api/v1/accounting-events/${eventId}/records`,
        {
          query: { dateFrom, dateTo, status: status || undefined, bizNo: bizNo || undefined, page, pageSize },
        },
      ),
    enabled: eventId != null,
    placeholderData: keepPreviousData,
  });

  const handleSearch = (values: { bizNo?: string; status?: string }) => {
    const next = new URLSearchParams(searchParams);
    if (values.bizNo?.trim()) next.set('bizNo', values.bizNo.trim());
    else next.delete('bizNo');
    if (values.status) next.set('status', values.status);
    else next.delete('status');
    next.delete('page');
    setSearchParams(next);
  };

  const handleEventChange = (value?: number) => {
    const next = new URLSearchParams(searchParams);
    if (value != null) next.set('eventId', String(value));
    else next.delete('eventId');
    next.delete('page');
    setSearchParams(next);
  };

  const handleRangeChange = (_: unknown, rangeStrings: [string | null, string | null] | null) => {
    const next = new URLSearchParams(searchParams);
    const [from, to] = rangeStrings ?? [null, null];
    next.set('dateFrom', from ?? dayjs().startOf('month').format('YYYY-MM-DD'));
    next.set('dateTo', to ?? dayjs().format('YYYY-MM-DD'));
    next.delete('page');
    setSearchParams(next);
  };

  const handlePageChange = (nextPage: number, nextPageSize: number) => {
    const next = new URLSearchParams(searchParams);
    if (nextPage > 1) next.set('page', String(nextPage));
    else next.delete('page');
    if (nextPageSize !== 20) next.set('pageSize', String(nextPageSize));
    else next.delete('pageSize');
    setSearchParams(next);
  };

  // 导出参数 = 当前 URL 筛选条件（与列表查询同口径；后端先 COUNT 校验上限再流式写出）
  const handleExport = () => {
    if (eventId == null) return;
    const query = new URLSearchParams({ dateFrom, dateTo });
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
      <Form
        layout="inline"
        onFinish={handleSearch}
        initialValues={{ bizNo, status: status || undefined }}
        style={{ rowGap: 8, marginBottom: 16 }}
      >
        <Form.Item label="会计事件" name="_event">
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
        </Form.Item>
        <Form.Item label="会计日期" name="_range" initialValue={[dayjs(dateFrom), dayjs(dateTo)]}>
          <DatePicker.RangePicker format="YYYY-MM-DD" onChange={handleRangeChange} style={{ width: 240 }} />
        </Form.Item>
        <Form.Item label="账务状态" name="status">
          <Select
            allowClear
            placeholder="全部"
            style={{ width: 130 }}
            options={[
              { value: 'NEW', label: '待生成' },
              { value: 'GENERATED', label: '已记账' },
              { value: 'GENERATED_ERROR', label: '生成失败' },
              { value: 'REV_GENERATED', label: '已红冲' },
              { value: 'NO_POSTING', label: '无需记账' },
            ]}
          />
        </Form.Item>
        <Form.Item label="业务单号" name="bizNo">
          <Input placeholder="精确匹配" allowClear style={{ width: 180 }} />
        </Form.Item>
        <Form.Item>
          <Button type="primary" htmlType="submit" loading={listQuery.isFetching}>
            查询
          </Button>
        </Form.Item>
        <Form.Item>
          <Button loading={exporting} onClick={handleExport} disabled={eventId == null}>
            导出
          </Button>
        </Form.Item>
      </Form>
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
          <ServerPagination page={page} pageSize={pageSize} total={listQuery.data?.total ?? 0} onChange={handlePageChange} />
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
