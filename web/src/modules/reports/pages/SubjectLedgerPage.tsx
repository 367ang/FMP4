import { keepPreviousData, useQuery } from '@tanstack/react-query';
import { Button, Card, Input, Space, Table, Typography } from 'antd';
import type { TableProps } from 'antd';
import { useEffect, useState } from 'react';

import { pageSubjectLedger } from '@/api/reports';
import type { SubjectLedgerRow } from '@/api/reports';
import { ApiError } from '@/api/client';
import AmountText from '@/components/AmountText';
import ErrorAlert from '@/components/ErrorAlert';
import { useExport } from '@/components/export/useExport';
import { ListToolbar, ServerPagination, MonthRangePicker, useUrlQueryState } from '@/components/server-list';

import SubjectLedgerEntriesDrawer, { type SubjectLedgerEntriesDrawerTarget } from '../components/SubjectLedgerEntriesDrawer';

/**
 * 科目明细账页（工单 05，概要设计 §9.1「三级科目 × 会计月汇总行 + 分录抽屉」）：
 * 月范围（≤12 个连续月，默认当月）+ 科目编码前缀 + 币种筛选；条件进 URL search params、
 * 服务端分页；期初/期末余额以「方向（借/贷/平）+ 绝对金额」展示，金额右对齐仅格式化（AmountText）；
 * 点行打开分录抽屉（可再穿到凭证）；导出与在线查询同一组筛选参数（useExport，失败 ErrorAlert 展示 traceId）。
 */
const DIRECTION_LABEL: Record<string, string> = { DEBIT: '借', CREDIT: '贷', ZERO: '平' };

function balanceCell(direction: string | undefined, amount: string | null | undefined) {
  return (
    <Space size={4}>
      <Typography.Text type="secondary">{DIRECTION_LABEL[direction ?? 'ZERO'] ?? '平'}</Typography.Text>
      <AmountText value={amount ?? null} />
    </Space>
  );
}

function subjectCell(code: string | null | undefined, name: string | null | undefined) {
  if (!code) return null;
  return (
    <span>
      <Typography.Text>{code}</Typography.Text>{' '}
      <Typography.Text type="secondary">{name}</Typography.Text>
    </span>
  );
}

function SubjectLedgerPage() {
  const { state, setConditions, setPagination, reset } = useUrlQueryState({
    extraKeys: ['subjectCode', 'currency'] as const,
    mode: 'month',
  });

  // 筛选草稿态：输入即时可编辑，点「查询」才落地进 URL（回到第 1 页）；URL 条件变化（重置/穿透带入）时同步
  const [draftSubjectCode, setDraftSubjectCode] = useState(state.extras.subjectCode ?? '');
  const [draftCurrency, setDraftCurrency] = useState(state.extras.currency ?? '');
  useEffect(() => {
    setDraftSubjectCode(state.extras.subjectCode ?? '');
    setDraftCurrency(state.extras.currency ?? '');
  }, [state.extras.subjectCode, state.extras.currency]);

  const listQuery = useQuery({
    queryKey: ['reports.subject-ledger', state.monthFrom, state.monthTo, state.extras.subjectCode, state.extras.currency, state.page, state.pageSize],
    queryFn: () =>
      pageSubjectLedger({
        monthFrom: state.monthFrom,
        monthTo: state.monthTo,
        subjectCode: state.extras.subjectCode ?? undefined,
        currency: state.extras.currency ?? undefined,
        page: state.page,
        pageSize: state.pageSize,
      }),
    placeholderData: keepPreviousData,
  });

  const applyDrafts = () => {
    setConditions({
      extras: {
        subjectCode: draftSubjectCode.trim() || null,
        currency: draftCurrency.trim() || null,
      },
    });
  };

  const { exporting, error: exportError, exportFile, clearError } = useExport();

  // 导出参数 = 当前 URL 筛选条件（与列表查询同口径；后端先校验行数上限再流式写出）
  const handleExport = () => {
    const query = new URLSearchParams({ monthFrom: state.monthFrom, monthTo: state.monthTo });
    if (state.extras.subjectCode) query.set('subjectCode', state.extras.subjectCode);
    if (state.extras.currency) query.set('currency', state.extras.currency);
    void exportFile(`/api/v1/reports/subject-ledger/export?${query.toString()}`, '科目明细账导出.xlsx');
  };

  // 分录抽屉目标（科目穿透第三跳：行 → 分录 → 凭证）
  const [entriesTarget, setEntriesTarget] = useState<SubjectLedgerEntriesDrawerTarget | undefined>(undefined);
  const openEntries = (row: SubjectLedgerRow) =>
    setEntriesTarget({ subjectCode: row.subjectCode ?? '', subjectName: row.subjectName, month: row.period ?? '', currency: row.currency ?? undefined });

  const error = listQuery.error instanceof ApiError ? listQuery.error : undefined;

  const columns: TableProps<SubjectLedgerRow>['columns'] = [
    {
      title: '序号',
      key: 'index',
      width: 64,
      render: (_, __, index) => (state.page - 1) * state.pageSize + index + 1,
    },
    { title: '会计期间', dataIndex: 'period', key: 'period', width: 100 },
    {
      title: '一级科目',
      key: 'root',
      width: 180,
      render: (_, row) => subjectCell(row.rootCode, row.rootName),
    },
    {
      title: '二级科目',
      key: 'parent',
      width: 180,
      render: (_, row) => subjectCell(row.parentCode, row.parentName),
    },
    {
      title: '三级科目',
      key: 'subject',
      width: 180,
      render: (_, row) => (
        <Button type="link" size="small" style={{ paddingInline: 0 }} aria-label={`分录明细 ${row.subjectCode ?? ''}`} onClick={() => openEntries(row)}>
          {subjectCell(row.subjectCode, row.subjectName)}
        </Button>
      ),
    },
    { title: '币种', dataIndex: 'currency', key: 'currency', width: 72 },
    {
      title: '期初余额',
      key: 'opening',
      align: 'right',
      width: 160,
      render: (_, row) => balanceCell(row.openingDirection, row.openingAmount),
    },
    {
      title: '借方发生',
      dataIndex: 'debitAmount',
      key: 'debit',
      align: 'right',
      width: 130,
      render: (v: string | undefined) => <AmountText value={v ?? null} />,
    },
    {
      title: '贷方发生',
      dataIndex: 'creditAmount',
      key: 'credit',
      align: 'right',
      width: 130,
      render: (v: string | undefined) => <AmountText value={v ?? null} />,
    },
    {
      title: '期末余额',
      key: 'closing',
      align: 'right',
      width: 160,
      render: (_, row) => balanceCell(row.closingDirection, row.closingAmount),
    },
  ];

  return (
    <Card>
      <Typography.Title level={4} style={{ fontSize: 20, fontWeight: 600, marginBottom: 16 }}>
        科目明细账
      </Typography.Title>
      <ListToolbar onSearch={applyDrafts} onReset={reset} onExport={handleExport} exporting={exporting} loading={listQuery.isFetching}>
        <Space size={8} wrap>
          <MonthRangePicker
            value={[state.monthFrom, state.monthTo]}
            onChange={([monthFrom, monthTo]) => setConditions({ monthFrom, monthTo })}
          />
          <Input
            aria-label="科目编码"
            placeholder="三级科目编码前缀"
            allowClear
            style={{ width: 160 }}
            value={draftSubjectCode}
            onChange={(e) => setDraftSubjectCode(e.target.value)}
          />
          <Input
            aria-label="币种"
            placeholder="币种"
            allowClear
            style={{ width: 100 }}
            value={draftCurrency}
            onChange={(e) => setDraftCurrency(e.target.value)}
          />
        </Space>
      </ListToolbar>
      <Typography.Paragraph type="secondary" style={{ marginBottom: 8 }}>
        行 = 三级科目 × 会计月（口径与科目余额表三级行一致）；月范围最多 12 个连续月；点行查看分录明细并可穿透到凭证。
      </Typography.Paragraph>
      {error ? (
        <div style={{ marginBottom: 16 }}>
          <ErrorAlert code={error.code} message={error.message} traceId={error.traceId ?? undefined} />
        </div>
      ) : null}
      {exportError ? (
        <div style={{ marginBottom: 16 }}>
          <ErrorAlert
            code={exportError.code}
            message={exportError.message}
            traceId={exportError.traceId ?? undefined}
            closable
            onClose={clearError}
          />
        </div>
      ) : null}
      <Table<SubjectLedgerRow>
        size="small"
        rowKey={(row) => `${row.subjectId}-${row.currency}-${row.period}`}
        columns={columns}
        dataSource={listQuery.data?.list ?? []}
        loading={listQuery.isFetching}
        pagination={false}
        locale={{ emptyText: '暂无数据' }}
        onRow={(row) => ({ onClick: () => openEntries(row) })}
      />
      <ServerPagination
        page={state.page}
        pageSize={state.pageSize}
        total={listQuery.data?.total ?? 0}
        onChange={(page, pageSize) => setPagination({ page, pageSize })}
      />
      <SubjectLedgerEntriesDrawer target={entriesTarget} onClose={() => setEntriesTarget(undefined)} />
    </Card>
  );
}

export default SubjectLedgerPage;
