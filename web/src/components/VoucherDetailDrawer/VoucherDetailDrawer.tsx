import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { Alert, Button, Drawer, Descriptions, Form, Input, message, Modal, Space, Tag, Typography } from 'antd';

import ConfirmDangerModal from '@/components/ConfirmDangerModal/ConfirmDangerModal';
import { useState } from 'react';

import { ApiError, httpClient } from '@/api/client';
import ErrorAlert from '@/components/ErrorAlert';
import AmountText from '@/components/AmountText';
import StatusTag from '@/components/StatusTag';
import { useExport } from '@/components/export/useExport';
import type { components } from '@/api/schema.d.ts';
import { useSession } from '@/app/session/session-context';

/**
 * 凭证分录明细抽屉（P4·12FE；P5-05 出现第二个使用方（科目明细账分录穿透），
 * 按 AGENTS.md 组件放置规则由 accounting 模块提升为全局组件）。
 *
 * 凭证头（三态分离 + 冲销双向穿透：冲销凭证「原凭证」入口 / 原凭证回链红冲凭证号）+
 * 分录明细（科目快照/借贷方向/金额十进制字符串右对齐，红冲行负数红字由 AmountText 承载）。
 * 复核操作仅手工凭证 PENDING 可用：复核通过走 ConfirmDangerModal（影响范围=生效进汇总投影）、
 * 驳回带必填原因；系统凭证 NOT_REQUIRED 不展示复核入口。
 * 导出分录（P5-06）：单张凭证分录 xlsx 下载，失败经 ErrorAlert 展示 traceId。
 */
type VoucherDetail = components['schemas']['VoucherDetailResponse'];
type VoucherEntry = components['schemas']['VoucherEntryResponse'];

function VoucherDetailDrawer({
  voucherId,
  onClose,
  onOpenVoucher,
}: {
  voucherId?: number;
  onClose: () => void;
  /** 冲销双向穿透：切换抽屉到指定凭证 */
  onOpenVoucher: (voucherId: number) => void;
}) {
  const { user } = useSession();
  const queryClient = useQueryClient();
  const [actionError, setActionError] = useState<ApiError | null>(null);
  const [approveOpen, setApproveOpen] = useState(false);
  const [rejectOpen, setRejectOpen] = useState(false);
  const [rejectForm] = Form.useForm<{ reason: string }>();
  const [messageApi, messageContextHolder] = message.useMessage();
  const { exporting: exportingEntries, error: exportError, exportFile, clearError: clearExportError } = useExport();

  const detailQuery = useQuery({
    queryKey: ['voucherDetail', voucherId, 'voucher-list'],
    queryFn: () => httpClient.get<VoucherDetail>(`/api/v1/vouchers/${voucherId}`),
    enabled: voucherId != null,
  });
  const entriesQuery = useQuery({
    queryKey: ['voucherEntries', voucherId, 'voucher-list'],
    queryFn: () => httpClient.get<VoucherEntry[]>(`/api/v1/vouchers/${voucherId}/entries`),
    enabled: voucherId != null,
  });

  const detail = detailQuery.data;
  const sourceType = detail?.sourceType ?? undefined;
  const reviewStatus = detail?.reviewStatus ?? undefined;
  const originalVoucherId = detail?.originalVoucherId ?? undefined;
  const originalVoucherNo = detail?.originalVoucherNo ?? undefined;
  const reversalVoucherNo = detail?.reversalVoucherNo ?? undefined;
  // 分录导出：单张凭证 xlsx（失败由 ErrorAlert 展示统一错误体与 traceId）
  const handleExportEntries = () => {
    if (voucherId == null) return;
    void exportFile(`/api/v1/vouchers/${voucherId}/entries/export`, `凭证明细_${voucherId}.xlsx`);
  };
  // 复核操作仅手工凭证待复核可用；系统凭证 NOT_REQUIRED 不展示（任务包 11/12）
  const canReview = sourceType === 'MANUAL' && reviewStatus === 'PENDING';

  const approveMutation = useMutation({
    mutationFn: () =>
      httpClient.post<Record<string, unknown>>(`/api/v1/vouchers/${voucherId}/review-approve`, {
        body: { operator: user?.username ?? '', requestId: crypto.randomUUID() },
      }),
  });
  const rejectMutation = useMutation({
    mutationFn: (reason: string) =>
      httpClient.post<Record<string, unknown>>(`/api/v1/vouchers/${voucherId}/review-reject`, {
        body: { reason, operator: user?.username ?? '', requestId: crypto.randomUUID() },
      }),
  });

  async function refresh() {
    await queryClient.invalidateQueries({ queryKey: ['voucherDetail', voucherId] });
    await queryClient.invalidateQueries({ queryKey: ['vouchers'] });
  }

  const entries = entriesQuery.data ?? [];

  return (
    <Drawer
      title={detail ? `凭证明细 · ${detail.voucherNo ?? ''}` : '凭证明细'}
      open={voucherId != null}
      onClose={onClose}
      width={880}
      destroyOnHidden
    >
      {messageContextHolder}
      {actionError && (
        <div style={{ marginBottom: 12 }}>
          <ErrorAlert
            code={actionError.code}
            message={actionError.message}
            details={actionError.details ?? undefined}
            traceId={actionError.traceId ?? undefined}
            closable
            onClose={() => setActionError(null)}
          />
        </div>
      )}
      {exportError && (
        <div style={{ marginBottom: 12 }}>
          <ErrorAlert
            code={exportError.code}
            message={exportError.message}
            details={exportError.details ?? undefined}
            traceId={exportError.traceId ?? undefined}
            closable
            onClose={clearExportError}
          />
        </div>
      )}
      {detail && (
        <>
          <Descriptions
            size="small"
            column={3}
            bordered
            items={[
              { key: 'no', label: '凭证号', children: detail.voucherNo ?? '—' },
              { key: 'date', label: '会计日期', children: detail.accountingDate ?? '—' },
              { key: 'family', label: '凭证族', children: detail.voucherFamily ?? '—' },
              { key: 'source', label: '来源', children: <StatusTag status={sourceType ?? ''} /> },
              { key: 'kind', label: '种类', children: <StatusTag status={detail.entryKind ?? ''} /> },
              { key: 'summary', label: '摘要', children: detail.summary ?? '—' },
              {
                key: 'review',
                label: '复核状态',
                children: <StatusTag status={reviewStatus ?? ''} kind="review" />,
              },
              { key: 'effective', label: '生效状态', children: <StatusTag status={detail.effectiveStatus ?? ''} /> },
              {
                key: 'reversal',
                label: '冲销状态',
                children: <StatusTag status={detail.reversalStatus ?? ''} kind="reversal" />,
              },
            ]}
          />
          {(originalVoucherId != null || reversalVoucherNo != null) && (
            <Alert
              type="info"
              showIcon
              style={{ marginTop: 12 }}
              message="冲销链路穿透"
              description={
                <Space direction="vertical" size={4}>
                  {originalVoucherId != null && (
                    <Button type="link" size="small" style={{ paddingInline: 0 }} onClick={() => onOpenVoucher(originalVoucherId)}>
                      查看原凭证 · {originalVoucherNo ?? `#${originalVoucherId}`}
                    </Button>
                  )}
                  {reversalVoucherNo != null && (
                    <Typography.Text>
                      原凭证已被红冲：有效红冲凭证 {reversalVoucherNo}
                    </Typography.Text>
                  )}
                </Space>
              }
            />
          )}
          <div style={{ display: 'flex', alignItems: 'center', justifyContent: 'space-between', margin: '16px 0 8px' }}>
            <Typography.Title level={5} style={{ margin: 0, fontSize: 14 }}>
              分录明细
            </Typography.Title>
            <Button size="small" loading={exportingEntries} onClick={handleExportEntries}>
              导出分录
            </Button>
          </div>
          <table style={{ width: '100%', borderCollapse: 'collapse', fontSize: 13 }} data-testid="voucher-entries">
            <thead>
              <tr>
                {['行号', '科目编码', '科目名称', '方向', '金额', '币种'].map((title) => (
                  <th
                    key={title}
                    style={{ textAlign: 'left', padding: '6px 8px', borderBottom: '1px solid var(--border, #e5e7eb)' }}
                  >
                    {title}
                  </th>
                ))}
              </tr>
            </thead>
            <tbody>
              {entries.map((row, index) => (
                <tr key={String(row.lineNo ?? index)}>
                  <td style={{ padding: '6px 8px' }}>{String(row.lineNo ?? index + 1)}</td>
                  <td style={{ padding: '6px 8px' }}>{row.subjectCode ?? '—'}</td>
                  <td style={{ padding: '6px 8px' }}>{row.subjectName ?? '—'}</td>
                  <td style={{ padding: '6px 8px' }}>
                    <Tag style={{ borderRadius: 999 }}>{row.direction === 'DEBIT' ? '借' : '贷'}</Tag>
                  </td>
                  <td style={{ padding: '6px 8px' }}>
                    <AmountText value={row.amount ?? ''} />
                  </td>
                  <td style={{ padding: '6px 8px' }}>{row.currency ?? '—'}</td>
                </tr>
              ))}
            </tbody>
          </table>
          {entries.length === 0 && !entriesQuery.isLoading && <Typography.Text type="secondary">无分录行</Typography.Text>}
          {canReview && (
            <Space style={{ marginTop: 16 }}>
              <Button
                type="primary"
                loading={approveMutation.isPending}
                onClick={() => {
                  setActionError(null);
                  setApproveOpen(true);
                }}
              >
                复核通过
              </Button>
              <Button
                danger
                loading={rejectMutation.isPending}
                onClick={() => {
                  setActionError(null);
                  setRejectOpen(true);
                }}
              >
                驳回
              </Button>
              <Typography.Text type="secondary">复核通过同事务生效进汇总（不可逆）；驳回仅改复核状态可重提。</Typography.Text>
            </Space>
          )}
        </>
      )}

      {/* 复核通过：危险确认——影响范围 = 原子生效进汇总投影（ATS-4 通过只一次投影） */}
      <ConfirmDangerModal
        open={approveOpen}
        title={detail ? `确认复核通过凭证「${detail.voucherNo ?? ''}」？` : ''}
        impact={
          <>
            <ul style={{ margin: 0, paddingLeft: 20 }}>
              <li>同一事务：PENDING→APPROVED + INACTIVE→EFFECTIVE + 汇总投影 APPLY；</li>
              <li>通过后不可直接编辑（只能红冲/回滚）；并发复核只有一方成功。</li>
            </ul>
            {approveMutation.error && (
              <ErrorAlert
                code={approveMutation.error instanceof ApiError ? approveMutation.error.code : 'COMMON_INTERNAL_ERROR'}
                message={approveMutation.error instanceof ApiError ? approveMutation.error.message : String(approveMutation.error)}
                traceId={approveMutation.error instanceof ApiError ? approveMutation.error.traceId ?? undefined : undefined}
                closable
                onClose={() => approveMutation.reset()}
              />
            )}
          </>
        }
        confirmText="确认复核通过"
        onCancel={() => setApproveOpen(false)}
        onConfirm={async () => {
          try {
            await approveMutation.mutateAsync();
            setApproveOpen(false);
            messageApi.success('复核通过，凭证已生效进入汇总', 3);
            await refresh();
          } catch (error) {
            setActionError(error instanceof ApiError ? error : new ApiError(0, { code: 'COMMON_INTERNAL_ERROR', message: String(error) }));
          }
        }}
      />

      {/* 驳回：必填原因；仅改复核状态不产生投影，可编辑重提 */}
      <Modal
        title="驳回凭证"
        open={rejectOpen}
        onCancel={() => setRejectOpen(false)}
        onOk={async () => {
          try {
            const { reason } = await rejectForm.validateFields();
            await rejectMutation.mutateAsync(reason.trim());
            setRejectOpen(false);
            rejectForm.resetFields();
            messageApi.success('已驳回（不产生投影），可编辑重提', 3);
            await refresh();
          } catch (error) {
            if (error instanceof ApiError || (error as Error).message) {
              setActionError(error instanceof ApiError ? error : new ApiError(0, { code: 'COMMON_INTERNAL_ERROR', message: String(error) }));
            }
          }
        }}
        confirmLoading={rejectMutation.isPending}
        okText="确认驳回"
        destroyOnHidden
      >
        <Form form={rejectForm} layout="vertical">
          <Form.Item
            label="驳回原因"
            name="reason"
            rules={[{ required: true, message: '请填写驳回原因（将展示给录入人用于修正重提）' }]}
          >
            <Input.TextArea rows={3} maxLength={200} placeholder="如 借贷方向与业务不符" />
          </Form.Item>
        </Form>
      </Modal>
    </Drawer>
  );
}

export default VoucherDetailDrawer;
