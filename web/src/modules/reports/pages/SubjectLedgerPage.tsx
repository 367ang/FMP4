import { keepPreviousData, useQuery } from '@tanstack/react-query';
import { Input, Space, Table } from 'antd';
import type { TableProps } from 'antd';
import { useEffect, useState } from 'react';

import { pageSubjectLedger } from '@/api/reports';
import type { SubjectLedgerRow } from '@/api/reports';
import { ApiError } from '@/api/client';
import AmountText from '@/components/AmountText';
import ErrorAlert from '@/components/ErrorAlert';
import { RowAction, RowActions } from '@/components/RowAction';
import PageShell from '@/components/PageShell';
import Panel from '@/components/Panel';
import { useExport } from '@/components/export/useExport';
import {
  ListEmptyState,
  ListToolbar,
  MonthRangePicker,
  ServerPagination,
  TableColumnSettings,
  useColumnSettings,
  useUrlQueryState,
} from '@/components/server-list';
import { balanceCell, subjectCell } from '../components/subjectCells';

import SubjectLedgerEntriesDrawer, { type SubjectLedgerEntriesDrawerTarget } from '../components/SubjectLedgerEntriesDrawer';

/**
 * 科目明细账页（工单 05，概要设计 §9.1「三级科目 × 会计月汇总行 + 分录抽屉」；B3b-2 B 端列表模式接线）：
 * 月范围（≤12 个连续月，默认当月）+ 科目编码前缀 + 币种筛选；条件进 URL search params、
 * 服务端分页；期初/期末余额以「方向（借/贷/平）+ 绝对金额」展示，金额右对齐仅格式化；
 * 点行打开分录抽屉（可再穿到凭证）；导出与在线查询同一组筛选参数（useExport，失败 ErrorAlert 展示 traceId）。
 * 列设置齿轮置于末列（期末余额）表头内居右（fmp4-cols.subject-ledger，页面无操作列）；空态两态；
 * 固定可视区（fill + scroll.y 仅触发固定表头）；排序不适用（报表默认序即业务序，契约未扩展，见任务 B3b-2 口径）。
 */

/** 列设置元数据（《规范》§8.4）：主标识列（一级科目）不可隐藏；pageKey = subject-ledger；表无操作列，齿轮置于末列表头 */
const SUBJECT_LEDGER_COLUMN_META = [
  { key: 'index', title: '序号' },
  { key: 'period', title: '会计期间' },
  { key: 'root', title: '一级科目', alwaysVisible: true },
  { key: 'parent', title: '二级科目' },
  { key: 'subject', title: '三级科目' },
  { key: 'currency', title: '币种' },
  { key: 'opening', title: '期初余额' },
  { key: 'debit', title: '借方发生' },
  { key: 'credit', title: '贷方发生' },
  { key: 'closing', title: '期末余额' },
] as const;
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
  // 列设置偏好（§8.4）：localStorage 键 fmp4-cols.subject-ledger，脏数据/超集安全回退全显
  const { hiddenKeys, toggleColumn, resetToDefault } = useColumnSettings('subject-ledger', SUBJECT_LEDGER_COLUMN_META);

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

  // 空态两态判定（§8.6）：科目编码/币种属筛选条件（期间/分页不算）
  const hasFilter = Boolean(state.extras.subjectCode || state.extras.currency);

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
        <RowActions>
          <RowAction ariaLabel={`分录明细 ${row.subjectCode ?? ''}`} onClick={() => openEntries(row)}>
            {subjectCell(row.subjectCode, row.subjectName)}
          </RowAction>
        </RowActions>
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
      // 列设置齿轮置于末列表头内居右（§8.4 骨架变体：页面无操作列）：偏好持久化 fmp4-cols.subject-ledger
      title: (
        <span className="fmp4-col-head-actions">
          期末余额
          <TableColumnSettings
            options={SUBJECT_LEDGER_COLUMN_META}
            hiddenKeys={hiddenKeys}
            onToggle={toggleColumn}
            onResetToDefault={resetToDefault}
          />
        </span>
      ),
      key: 'closing',
      align: 'right',
      width: 160,
      render: (_, row) => balanceCell(row.closingDirection, row.closingAmount),
    },
  ];

  // 列设置过滤（§8.4）：以 hiddenKeys 过滤传入 Table 的 columns
  const tableColumns = columns.filter((c) => !hiddenKeys.has(String(c.key)));

  return (
    <PageShell
      title="科目明细账"
      description="行 = 三级科目 × 会计月（口径与科目余额表三级行一致）；月范围最多 12 个连续月；点行查看分录明细并可穿透到凭证。"
      fill
    >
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
      <Panel>
        <Table<SubjectLedgerRow>
          size="small"
          rowKey={(row) => `${row.subjectId}-${row.currency}-${row.period}`}
          columns={tableColumns}
          dataSource={listQuery.data?.list ?? []}
          loading={listQuery.isFetching}
          pagination={false}
          scroll={
            // 固定可视区（§8.4 增补）：scroll.y 仅用于触发 rc-table 固定表头模式，
            // 表格体实际高度由 skin `.fmp4-page-shell--fill` 的 flex 链接管
            { x: 1400, y: 240 }
          }
          locale={{
            // 空态两态（§8.6）：有筛选条件空 → no-result；无条件空 → no-data（只读报表无引导动作）
            emptyText: hasFilter ? (
              <ListEmptyState type="no-result" onReset={reset} />
            ) : (
              <ListEmptyState type="no-data" />
            ),
          }}
          onRow={(row) => ({ onClick: () => openEntries(row) })}
        />
        <ServerPagination
          page={state.page}
          pageSize={state.pageSize}
          total={listQuery.data?.total ?? 0}
          onChange={(page, pageSize) => setPagination({ page, pageSize })}
        />
      </Panel>
      <SubjectLedgerEntriesDrawer target={entriesTarget} onClose={() => setEntriesTarget(undefined)} />
    </PageShell>
  );
}

export default SubjectLedgerPage;
