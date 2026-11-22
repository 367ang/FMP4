import { useQuery, keepPreviousData } from '@tanstack/react-query';
import { Button, Card, DatePicker, Form, Input, Select, Table, Typography } from 'antd';
import type { TableProps } from 'antd';
import dayjs from 'dayjs';
import { useState } from 'react';
import { useSearchParams } from 'react-router-dom';

import { httpClient } from '@/api/client';
import ServerPagination from '@/components/server-list/ServerPagination';
import { parsePagination } from '@/components/server-list/queryParams';
import StatusTag from '@/components/StatusTag';
import VoucherDetailDrawer from '../components/VoucherDetailDrawer';

/**
 * 凭证列表页（P4·12FE，概要设计 §6.6 查询口径）：凭证号/日期范围（默认当月、跨度最多 31 天）/
 * 来源/凭证种类/三态筛选（条件进 URL search params、服务端分页）；行打开分录明细抽屉——
 * 冲销双向穿透、复核/驳回操作（手工凭证 PENDING）、红冲/回滚状态中性灰、负数金额红字。
 */
type VoucherRow = Record<string, unknown>;

function rowStr(row: VoucherRow, key: string): string {
  return row[key] == null ? '—' : String(row[key]);
}

function VoucherListPage() {
  const [searchParams, setSearchParams] = useSearchParams();
  const voucherNo = searchParams.get('voucherNo') ?? '';
  const dateFrom = searchParams.get('dateFrom') ?? dayjs().startOf('month').format('YYYY-MM-DD');
  const dateTo = searchParams.get('dateTo') ?? dayjs().format('YYYY-MM-DD');
  const sourceType = searchParams.get('sourceType') ?? '';
  const entryKind = searchParams.get('entryKind') ?? '';
  const reviewStatus = searchParams.get('reviewStatus') ?? '';
  const effectiveStatus = searchParams.get('effectiveStatus') ?? '';
  const { page, pageSize } = parsePagination(searchParams);

  const [detailId, setDetailId] = useState<number | undefined>(undefined);

  const listQuery = useQuery({
    queryKey: ['vouchers', voucherNo, dateFrom, dateTo, sourceType, entryKind, reviewStatus, effectiveStatus, page, pageSize],
    queryFn: () =>
      httpClient.get<{ total?: number; list?: VoucherRow[] }>('/api/v1/vouchers', {
        query: {
          voucherNo: voucherNo || undefined,
          dateFrom,
          dateTo,
          sourceType: sourceType || undefined,
          entryKind: entryKind || undefined,
          reviewStatus: reviewStatus || undefined,
          effectiveStatus: effectiveStatus || undefined,
          page,
          pageSize,
        },
      }),
    placeholderData: keepPreviousData,
  });

  const handleSearch = (values: Record<string, string | undefined>) => {
    const next = new URLSearchParams(searchParams);
    const setOrDelete = (key: string, value?: string) => {
      if (value) next.set(key, value);
      else next.delete(key);
    };
    setOrDelete('voucherNo', values.voucherNo?.trim() || undefined);
    setOrDelete('sourceType', values.sourceType || undefined);
    setOrDelete('entryKind', values.entryKind || undefined);
    setOrDelete('reviewStatus', values.reviewStatus || undefined);
    setOrDelete('effectiveStatus', values.effectiveStatus || undefined);
    // 筛选变化后回到第一页
    next.delete('page');
    setSearchParams(next);
  };

  const handleRangeChange = (_: unknown, rangeStrings: [string | null, string | null] | null) => {
    const next = new URLSearchParams(searchParams);
    const [from, to] = rangeStrings ?? [null, null];
    if (from) next.set('dateFrom', from);
    else next.set('dateFrom', dayjs().startOf('month').format('YYYY-MM-DD'));
    if (to) next.set('dateTo', to);
    else next.set('dateTo', dayjs().format('YYYY-MM-DD'));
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

  const columns: TableProps<VoucherRow>['columns'] = [
    {
      title: '凭证号',
      dataIndex: 'voucher_no',
      key: 'voucher_no',
      width: 200,
      render: (_, row) => (
        <Button type="link" size="small" style={{ paddingInline: 0 }} onClick={() => setDetailId(Number(row.id))}>
          {rowStr(row, 'voucher_no')}
        </Button>
      ),
    },
    { title: '会计日期', dataIndex: 'accounting_date', key: 'accounting_date', width: 110 },
    { title: '来源', dataIndex: 'source_type', key: 'source_type', width: 100, render: (v: string) => <StatusTag status={v} /> },
    { title: '种类', dataIndex: 'entry_kind', key: 'entry_kind', width: 100, render: (v: string) => <StatusTag status={v} /> },
    {
      title: '复核状态',
      dataIndex: 'review_status',
      key: 'review_status',
      width: 110,
      render: (v: string) => <StatusTag status={v} kind="review" />,
    },
    {
      title: '生效状态',
      dataIndex: 'effective_status',
      key: 'effective_status',
      width: 100,
      render: (v: string) => <StatusTag status={v} />,
    },
    {
      title: '冲销状态',
      dataIndex: 'reversal_status',
      key: 'reversal_status',
      width: 100,
      render: (v: string) => <StatusTag status={v} kind="reversal" />,
    },
    { title: '摘要', dataIndex: 'summary', key: 'summary', ellipsis: true },
    {
      title: '操作',
      key: 'actions',
      width: 100,
      render: (_, row) => (
        <Button type="link" size="small" style={{ paddingInline: 0 }} onClick={() => setDetailId(Number(row.id))}>
          分录明细
        </Button>
      ),
    },
  ];

  return (
    <Card>
      <Typography.Title level={4} style={{ fontSize: 20, fontWeight: 600, marginBottom: 16 }}>
        凭证查询
      </Typography.Title>
      <Form
        layout="inline"
        onFinish={handleSearch}
        initialValues={{ voucherNo, sourceType: sourceType || undefined, entryKind: entryKind || undefined, reviewStatus: reviewStatus || undefined, effectiveStatus: effectiveStatus || undefined }}
        style={{ rowGap: 8, marginBottom: 16 }}
      >
        <Form.Item label="凭证号" name="voucherNo">
          <Input placeholder="模糊/精确查询" allowClear style={{ width: 180 }} />
        </Form.Item>
        <Form.Item label="会计日期" name="_range" initialValue={[dayjs(dateFrom), dayjs(dateTo)]}>
          <DatePicker.RangePicker format="YYYY-MM-DD" onChange={handleRangeChange} style={{ width: 240 }} />
        </Form.Item>
        <Form.Item label="来源" name="sourceType">
          <Select allowClear placeholder="全部" style={{ width: 110 }} options={[{ value: 'SYSTEM', label: '系统凭证' }, { value: 'MANUAL', label: '手工凭证' }]} />
        </Form.Item>
        <Form.Item label="种类" name="entryKind">
          <Select allowClear placeholder="全部" style={{ width: 110 }} options={[{ value: 'NORMAL', label: '普通' }, { value: 'REVERSAL', label: '红冲凭证' }]} />
        </Form.Item>
        <Form.Item label="复核状态" name="reviewStatus">
          <Select
            allowClear
            placeholder="全部"
            style={{ width: 120 }}
            options={[
              { value: 'NOT_REQUIRED', label: '无需复核' },
              { value: 'PENDING', label: '待复核' },
              { value: 'APPROVED', label: '已复核' },
              { value: 'REJECTED', label: '已驳回' },
            ]}
          />
        </Form.Item>
        <Form.Item label="生效状态" name="effectiveStatus">
          <Select
            allowClear
            placeholder="全部"
            style={{ width: 110 }}
            options={[
              { value: 'INACTIVE', label: '未生效' },
              { value: 'EFFECTIVE', label: '已生效' },
            ]}
          />
        </Form.Item>
        <Form.Item>
          <Button type="primary" htmlType="submit" loading={listQuery.isFetching}>
            查询
          </Button>
        </Form.Item>
      </Form>
      <Typography.Paragraph type="secondary" style={{ marginBottom: 8 }}>
        查询日期跨度最多 31 天（§4.2）；红冲/回滚状态为中性灰展示，红冲行金额为负数（红色）。
      </Typography.Paragraph>
      <Table<VoucherRow>
        size="small"
        rowKey={(row) => String(row.id)}
        columns={columns}
        dataSource={listQuery.data?.list ?? []}
        loading={listQuery.isFetching}
        pagination={false}
        locale={{ emptyText: '暂无凭证' }}
      />
      <ServerPagination page={page} pageSize={pageSize} total={listQuery.data?.total ?? 0} onChange={handlePageChange} />

      <VoucherDetailDrawer
        voucherId={detailId}
        onClose={() => setDetailId(undefined)}
        onOpenVoucher={(id) => setDetailId(id)}
      />
    </Card>
  );
}

export default VoucherListPage;
