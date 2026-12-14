import { keepPreviousData, useQuery } from '@tanstack/react-query';
import { Input, Select, Space, Segmented, Table } from 'antd';
import type { TableProps } from 'antd';
import { useEffect, useState } from 'react';
import { Link, useSearchParams } from 'react-router-dom';

import { pageSubjectBalances } from '@/api/reports';
import type { SubjectBalanceRow } from '@/api/reports';
import { ApiError } from '@/api/client';
import AmountText from '@/components/AmountText';
import ErrorAlert from '@/components/ErrorAlert';
import PageShell from '@/components/PageShell';
import Panel from '@/components/Panel';
import { useExport } from '@/components/export/useExport';
import {
  DayRangePicker,
  ListEmptyState,
  ListToolbar,
  MonthRangePicker,
  ServerPagination,
  TableColumnSettings,
  useColumnSettings,
  useUrlQueryState,
} from '@/components/server-list';
import { balanceCell, subjectCell } from '../components/subjectCells';

/**
 * 科目余额表页（工单 03，概要设计 §9.1；工单 04 增导出；工单 05 增三级行科目穿透；B3b-2 B 端列表
 * 模式接线）：日/月维度切换（日 ≤31 天、月 ≤12 个连续月，默认当月）、科目级别（一/二/三级）、
 * 科目编码前缀、币种筛选；条件进 URL search params、服务端分页；期初/期末余额以「方向（借/贷/平）+
 * 绝对金额」展示，金额右对齐仅格式化（AmountText）；导出与在线查询同一组筛选参数（下载钩子，
 * 失败 ErrorAlert 展示 traceId）；三级行科目链接穿透到科目明细账（带科目编码与当前期间范围，
 * 工单 05 科目穿透第一跳）。列设置齿轮置于末列（期末余额）表头内居右（fmp4-cols.subject-balances，
 * 页面无操作列）；空态两态；固定可视区（fill + scroll.y 仅触发固定表头）；排序不适用（报表默认序
 * 即业务序，契约未扩展，见任务 B3b-2 口径）。
 */
const LEVEL_OPTIONS = [
  { value: '1', label: '一级科目' },
  { value: '2', label: '二级科目' },
  { value: '3', label: '三级科目（末级）' },
];

/** 列设置元数据（《规范》§8.4）：主标识列（一级科目）不可隐藏；pageKey = subject-balances；表无操作列，齿轮置于末列表头 */
const SUBJECT_BALANCE_COLUMN_META = [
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

function SubjectBalancePage() {
  const [searchParams] = useSearchParams();
  // 维度决定 URL 状态模式：DAY → 日模式（dateFrom/dateTo），MONTH → 月模式（monthFrom/monthTo）
  const dimension = searchParams.get('dimension') === 'DAY' ? 'DAY' : 'MONTH';
  const mode = dimension === 'DAY' ? 'day' : 'month';
  const { state, setConditions, setPagination, reset } = useUrlQueryState({
    extraKeys: ['dimension', 'level', 'subjectCode', 'currency'] as const,
    mode,
  });

  const level = state.extras.level ?? '3';
  // 列设置偏好（§8.4）：localStorage 键 fmp4-cols.subject-balances，脏数据/超集安全回退全显
  const { hiddenKeys, toggleColumn, resetToDefault } = useColumnSettings('subject-balances', SUBJECT_BALANCE_COLUMN_META);
  // 期间轴：日模式取 dateFrom/dateTo、月模式取 monthFrom/monthTo（联合类型按字段存在性收窄）
  const from = 'dateFrom' in state ? state.dateFrom : state.monthFrom;
  const to = 'dateTo' in state ? state.dateTo : state.monthTo;
  // 筛选草稿态：输入即时可编辑，点「查询」才落地进 URL（回到第 1 页）；URL 条件变化（重置/维度切换）时同步
  const [draftLevel, setDraftLevel] = useState(level);
  const [draftSubjectCode, setDraftSubjectCode] = useState(state.extras.subjectCode ?? '');
  const [draftCurrency, setDraftCurrency] = useState(state.extras.currency ?? '');
  useEffect(() => {
    setDraftLevel(state.extras.level ?? '3');
    setDraftSubjectCode(state.extras.subjectCode ?? '');
    setDraftCurrency(state.extras.currency ?? '');
  }, [state.extras.level, state.extras.subjectCode, state.extras.currency]);

  const listQuery = useQuery({
    queryKey: ['reports.subject-balances', dimension, from, to, level, state.extras.subjectCode, state.extras.currency, state.page, state.pageSize],
    queryFn: () =>
      pageSubjectBalances({
        dimension,
        from,
        to,
        level: Number(level),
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
        level: draftLevel === '3' ? null : draftLevel,
        subjectCode: draftSubjectCode.trim() || null,
        currency: draftCurrency.trim() || null,
      },
    });
  };

  const { exporting, error: exportError, exportFile, clearError } = useExport();

  // 导出参数 = 当前 URL 筛选条件（与列表查询同口径；后端先校验行数上限再流式写出）
  const handleExport = () => {
    const query = new URLSearchParams({ dimension, from, to, level });
    if (state.extras.subjectCode) query.set('subjectCode', state.extras.subjectCode);
    if (state.extras.currency) query.set('currency', state.extras.currency);
    void exportFile(`/api/v1/reports/subject-balances/export?${query.toString()}`, '科目余额表导出.xlsx');
  };

  const error = listQuery.error instanceof ApiError ? listQuery.error : undefined;

  // 空态两态判定（§8.6）：科目编码/币种/非默认级别属筛选条件（期间/维度/分页不算）
  const hasFilter = Boolean(
    state.extras.subjectCode || state.extras.currency || (state.extras.level && state.extras.level !== '3'),
  );

  const columns: TableProps<SubjectBalanceRow>['columns'] = [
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
      render: (_, row) =>
        row.level === 2 ? subjectCell(row.subjectCode, row.subjectName) : subjectCell(row.parentCode, row.parentName),
    },
    {
      title: '三级科目',
      key: 'subject',
      width: 180,
      render: (_, row) =>
        // 三级行穿透（科目穿透第一跳）：带科目编码与当前期间范围跳科目明细账（明细账按月，日维度取所在月）
        row.level === 3 && row.subjectCode ? (
          <Link
            aria-label={`穿透到科目明细账 ${row.subjectCode}`}
            to={`/reports/subject-ledger?subjectCode=${encodeURIComponent(row.subjectCode)}&monthFrom=${from.slice(0, 7)}&monthTo=${to.slice(0, 7)}`}
          >
            {subjectCell(row.subjectCode, row.subjectName)}
          </Link>
        ) : null,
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
      // 列设置齿轮置于末列表头内居右（§8.4 骨架变体：页面无操作列）：偏好持久化 fmp4-cols.subject-balances
      title: (
        <span className="fmp4-col-head-actions">
          期末余额
          <TableColumnSettings
            options={SUBJECT_BALANCE_COLUMN_META}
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
      title="科目余额表"
      description="期初/期末余额按「方向 + 绝对值」展示；一/二级行为其末级后代科目汇总；日维度最多 31 天、月维度最多 12 个连续月。"
      fill
    >
      <ListToolbar onSearch={applyDrafts} onReset={reset} onExport={handleExport} exporting={exporting} loading={listQuery.isFetching}>
        <Space size={8} wrap>
          <Segmented
            aria-label="维度"
            value={dimension}
            options={[
              { value: 'MONTH', label: '按月' },
              { value: 'DAY', label: '按日' },
            ]}
            onChange={(v) => setConditions({ extras: { dimension: v as string } })}
          />
          {dimension === 'DAY' ? (
            <DayRangePicker value={[from, to]} onChange={([dateFrom, dateTo]) => setConditions({ dateFrom, dateTo })} />
          ) : (
            <MonthRangePicker
              value={[from, to]}
              onChange={([monthFrom, monthTo]) => setConditions({ monthFrom, monthTo })}
            />
          )}
          <Select
            aria-label="科目级别"
            value={draftLevel}
            options={LEVEL_OPTIONS}
            style={{ width: 140 }}
            onChange={setDraftLevel}
          />
          <Input
            aria-label="科目编码"
            placeholder="科目编码前缀"
            allowClear
            style={{ width: 150 }}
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
        <Table<SubjectBalanceRow>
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
        />
        <ServerPagination
          page={state.page}
          pageSize={state.pageSize}
          total={listQuery.data?.total ?? 0}
          onChange={(page, pageSize) => setPagination({ page, pageSize })}
        />
      </Panel>
    </PageShell>
  );
}

export default SubjectBalancePage;
