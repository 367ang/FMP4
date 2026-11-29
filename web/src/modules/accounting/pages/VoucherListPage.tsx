import { useQuery, keepPreviousData } from '@tanstack/react-query';
import { Button, Card, Input, Select, Table, Typography } from 'antd';
import type { TableProps } from 'antd';
import { useState } from 'react';

import { httpClient } from '@/api/client';
import ErrorAlert from '@/components/ErrorAlert';
import { DayRangePicker, ListToolbar, ServerPagination, useDraftFilters, useUrlQueryState } from '@/components/server-list';
import StatusTag from '@/components/StatusTag';
import { useExport } from '@/components/export/useExport';
import type { components } from '@/api/schema.d.ts';
import VoucherDetailDrawer from '../components/VoucherDetailDrawer';

/**
 * 凭证列表页（P4·12FE，概要设计 §6.6 查询口径；P5-07 统一交互 N5）：
 * ListToolbar（查询/重置/导出）+ DayRangePicker + useUrlQueryState 日模式——
 * 凭证号/日期范围（默认整月、跨度最多 31 天）/来源/凭证种类/三态筛选（条件进 URL search params、
 * 服务端分页）；重置清空条件并恢复整月默认；导出与在线查询同一组筛选参数；凭证号后端为
 * 精确等值匹配；行打开分录明细抽屉——冲销双向穿透、复核/驳回操作（手工凭证 PENDING）、
 * 红冲/回滚状态中性灰、负数金额红字。
 */
type VoucherRow = components['schemas']['VoucherListResponse'];

const EXTRA_KEYS = ['voucherNo', 'sourceType', 'entryKind', 'reviewStatus', 'effectiveStatus'] as const;

function VoucherListPage() {
  const { state, setConditions, setPagination, reset } = useUrlQueryState({ extraKeys: EXTRA_KEYS });
  const voucherNo = state.extras.voucherNo ?? '';
  const sourceType = state.extras.sourceType ?? '';
  const entryKind = state.extras.entryKind ?? '';
  const reviewStatus = state.extras.reviewStatus ?? '';
  const effectiveStatus = state.extras.effectiveStatus ?? '';

  // 草稿态筛选：输入即时可编辑，点「查询」才落地进 URL（回到第 1 页）
  const { drafts, setDraft, search } = useDraftFilters(EXTRA_KEYS, state.extras, (extras) => setConditions({ extras }), reset);

  const [detailId, setDetailId] = useState<number | undefined>(undefined);
  const { exporting, error: exportError, exportFile, clearError } = useExport();

  const listQuery = useQuery({
    queryKey: ['vouchers', voucherNo, state.dateFrom, state.dateTo, sourceType, entryKind, reviewStatus, effectiveStatus, state.page, state.pageSize],
    queryFn: () =>
      httpClient.get<components['schemas']['PageResponseVoucherListResponse']>('/api/v1/vouchers', {
        query: {
          voucherNo: voucherNo || undefined,
          dateFrom: state.dateFrom,
          dateTo: state.dateTo,
          sourceType: sourceType || undefined,
          entryKind: entryKind || undefined,
          reviewStatus: reviewStatus || undefined,
          effectiveStatus: effectiveStatus || undefined,
          page: state.page,
          pageSize: state.pageSize,
        },
      }),
    placeholderData: keepPreviousData,
  });

  const handleSearch = () => {
    search({
      voucherNo: (drafts.voucherNo ?? '').trim() || null,
      sourceType: drafts.sourceType || null,
      entryKind: drafts.entryKind || null,
      reviewStatus: drafts.reviewStatus || null,
      effectiveStatus: drafts.effectiveStatus || null,
    });
  };

  // 导出参数 = 当前 URL 筛选条件（与列表查询同口径；后端先 COUNT 校验上限再流式写出）
  const handleExport = () => {
    const query = new URLSearchParams({ dateFrom: state.dateFrom, dateTo: state.dateTo });
    if (voucherNo) query.set('voucherNo', voucherNo);
    if (sourceType) query.set('sourceType', sourceType);
    if (entryKind) query.set('entryKind', entryKind);
    if (reviewStatus) query.set('reviewStatus', reviewStatus);
    if (effectiveStatus) query.set('effectiveStatus', effectiveStatus);
    void exportFile(`/api/v1/vouchers/export?${query.toString()}`, '凭证列表导出.xlsx');
  };

  const columns: TableProps<VoucherRow>['columns'] = [
    {
      title: '凭证号',
      dataIndex: 'voucher_no',
      key: 'voucher_no',
      width: 200,
      render: (_, row) => (
        <Button type="link" size="small" style={{ paddingInline: 0 }} onClick={() => setDetailId(Number(row.id))}>
          {row.voucher_no ?? '—'}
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
      <ListToolbar onSearch={handleSearch} onReset={reset} onExport={handleExport} loading={listQuery.isFetching} exporting={exporting}>
        <Input
          aria-label="凭证号"
          placeholder="精确匹配"
          allowClear
          style={{ width: 180 }}
          value={drafts.voucherNo ?? ''}
          onChange={(e) => setDraft('voucherNo', e.target.value)}
        />
        <DayRangePicker value={[state.dateFrom, state.dateTo]} onChange={([dateFrom, dateTo]) => setConditions({ dateFrom, dateTo })} />
        <Select
          aria-label="来源"
          allowClear
          placeholder="全部"
          style={{ width: 110 }}
          value={drafts.sourceType || undefined}
          onChange={(v) => setDraft('sourceType', v ?? '')}
          options={[{ value: 'SYSTEM', label: '系统凭证' }, { value: 'MANUAL', label: '手工凭证' }]}
        />
        <Select
          aria-label="种类"
          allowClear
          placeholder="全部"
          style={{ width: 110 }}
          value={drafts.entryKind || undefined}
          onChange={(v) => setDraft('entryKind', v ?? '')}
          options={[{ value: 'NORMAL', label: '普通' }, { value: 'REVERSAL', label: '红冲凭证' }]}
        />
        <Select
          aria-label="复核状态"
          allowClear
          placeholder="全部"
          style={{ width: 120 }}
          value={drafts.reviewStatus || undefined}
          onChange={(v) => setDraft('reviewStatus', v ?? '')}
          options={[
            { value: 'NOT_REQUIRED', label: '无需复核' },
            { value: 'PENDING', label: '待复核' },
            { value: 'APPROVED', label: '已复核' },
            { value: 'REJECTED', label: '已驳回' },
          ]}
        />
        <Select
          aria-label="生效状态"
          allowClear
          placeholder="全部"
          style={{ width: 110 }}
          value={drafts.effectiveStatus || undefined}
          onChange={(v) => setDraft('effectiveStatus', v ?? '')}
          options={[
            { value: 'INACTIVE', label: '未生效' },
            { value: 'EFFECTIVE', label: '已生效' },
          ]}
        />
      </ListToolbar>
      <Typography.Paragraph type="secondary" style={{ marginBottom: 8 }}>
        凭证号为精确匹配；查询日期跨度最多 31 天（§4.2）；红冲/回滚状态为中性灰展示，红冲行金额为负数（红色）。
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
      <Table<VoucherRow>
        size="small"
        rowKey={(row) => String(row.id)}
        columns={columns}
        dataSource={listQuery.data?.list ?? []}
        loading={listQuery.isFetching}
        pagination={false}
        locale={{ emptyText: '暂无凭证' }}
      />
      <ServerPagination page={state.page} pageSize={state.pageSize} total={listQuery.data?.total ?? 0} onChange={(page, pageSize) => setPagination({ page, pageSize })} />

      <VoucherDetailDrawer
        voucherId={detailId}
        onClose={() => setDetailId(undefined)}
        onOpenVoucher={(id) => setDetailId(id)}
      />
    </Card>
  );
}

export default VoucherListPage;
