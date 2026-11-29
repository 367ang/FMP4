import { keepPreviousData, useQuery } from '@tanstack/react-query';
import { Button, Drawer, Empty, Table, Typography } from 'antd';
import type { TableProps } from 'antd';
import { useState } from 'react';

import { pageSubjectLedgerEntries } from '@/api/reports';
import type { SubjectLedgerEntryRow } from '@/api/reports';
import { ApiError } from '@/api/client';
import AmountText from '@/components/AmountText';
import ErrorAlert from '@/components/ErrorAlert';
import VoucherDetailDrawer from '@/components/VoucherDetailDrawer';
import ServerPagination from '@/components/server-list/ServerPagination';

/**
 * 科目明细账分录抽屉（工单 05，模块私有）：某三级科目某月**有效凭证**的分录行
 * （会计日期/凭证号/摘要/方向/金额，服务端分页）；科目穿透第三跳——抽屉内每行
 * 可穿到凭证（打开全局 VoucherDetailDrawer，按 voucherId）。
 * 行 = 凭证头摘要（后端兜底分录 attrs 的 SUMMARY）；红冲负数行由 AmountText 红字承载。
 */
export interface SubjectLedgerEntriesDrawerTarget {
  subjectCode: string;
  subjectName: string | null | undefined;
  /** 会计月 yyyy-MM（明细账行期间） */
  month: string;
  currency: string | undefined;
}

function SubjectLedgerEntriesDrawer({
  target,
  onClose,
}: {
  target: SubjectLedgerEntriesDrawerTarget | undefined;
  onClose: () => void;
}) {
  const [page, setPage] = useState(1);
  const [pageSize, setPageSize] = useState(20);
  const [voucherId, setVoucherId] = useState<number | undefined>(undefined);

  const entriesQuery = useQuery({
    queryKey: ['reports.subject-ledger-entries', target?.subjectCode, target?.month, target?.currency, page, pageSize],
    queryFn: () =>
      pageSubjectLedgerEntries({
        subjectCode: target!.subjectCode,
        month: target!.month,
        currency: target!.currency,
        page,
        pageSize,
      }),
    enabled: target != null,
    placeholderData: keepPreviousData,
  });

  const error = entriesQuery.error instanceof ApiError ? entriesQuery.error : undefined;

  const columns: TableProps<SubjectLedgerEntryRow>['columns'] = [
    { title: '会计日期', dataIndex: 'accountingDate', key: 'accountingDate', width: 110 },
    {
      title: '凭证号',
      dataIndex: 'voucherNo',
      key: 'voucherNo',
      width: 190,
      render: (_, row) => (
        <Button
          type="link"
          size="small"
          style={{ paddingInline: 0 }}
          aria-label={`穿透到凭证 ${row.voucherNo ?? ''}`}
          onClick={() => setVoucherId(Number(row.voucherId))}
        >
          {row.voucherNo ?? '—'}
        </Button>
      ),
    },
    { title: '摘要', dataIndex: 'summary', key: 'summary', ellipsis: true },
    {
      title: '方向',
      dataIndex: 'direction',
      key: 'direction',
      width: 72,
      render: (v: string | undefined) => (v === 'DEBIT' ? '借' : v === 'CREDIT' ? '贷' : '—'),
    },
    {
      title: '金额',
      dataIndex: 'amount',
      key: 'amount',
      align: 'right',
      width: 130,
      render: (v: string | undefined) => <AmountText value={v ?? null} />,
    },
    { title: '币种', dataIndex: 'currency', key: 'currency', width: 72 },
  ];

  return (
    <Drawer
      title={target ? `分录明细 · ${target.subjectCode}${target.subjectName ? ` ${target.subjectName}` : ''} · ${target.month}` : '分录明细'}
      open={target != null}
      onClose={onClose}
      width={880}
      destroyOnHidden
    >
      {target ? (
        <>
          {error ? (
            <div style={{ marginBottom: 16 }}>
              <ErrorAlert code={error.code} message={error.message} traceId={error.traceId ?? undefined} />
            </div>
          ) : null}
          <Table<SubjectLedgerEntryRow>
            size="small"
            rowKey={(row, index) => `${row.voucherId}-${index}`}
            columns={columns}
            dataSource={entriesQuery.data?.list ?? []}
            loading={entriesQuery.isFetching}
            pagination={false}
            locale={{ emptyText: <Empty description="该科目该月无有效分录" /> }}
          />
          <ServerPagination
            page={page}
            pageSize={pageSize}
            total={entriesQuery.data?.total ?? 0}
            onChange={(nextPage, nextPageSize) => {
              setPage(nextPage);
              setPageSize(nextPageSize);
            }}
          />
          <Typography.Paragraph type="secondary" style={{ marginTop: 8, marginBottom: 0 }}>
            仅列示有效凭证（未复核/已回滚凭证不出现）；点击凭证号穿透到凭证明细。
          </Typography.Paragraph>
          <VoucherDetailDrawer
            voucherId={voucherId}
            onClose={() => setVoucherId(undefined)}
            onOpenVoucher={(id) => setVoucherId(id)}
          />
        </>
      ) : null}
    </Drawer>
  );
}

export default SubjectLedgerEntriesDrawer;
