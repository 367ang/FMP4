import { useMutation, useQuery } from '@tanstack/react-query';
import { Alert, Descriptions, message } from 'antd';
import { useMemo, useState } from 'react';
import { useSearchParams } from 'react-router-dom';

import { ApiError, httpClient } from '@/api/client';
import type { components } from '@/api/schema';
import ErrorAlert from '@/components/ErrorAlert';
import PageShell from '@/components/PageShell';
import StatusTag from '@/components/StatusTag';
import ManualVoucherForm from '../components/ManualVoucherForm';
import type { ManualVoucherBackfill } from '../components/ManualVoucherForm';

/** 统一错误体 → 页面级 ApiError（非 ApiError 的异常兜底包装） */
function toApiError(error: Error): ApiError {
  return error instanceof ApiError
    ? error
    : new ApiError(0, { code: 'COMMON_INTERNAL_ERROR', message: error.message });
}

/**
 * 凭证详情/分录响应为后端 Map 松散契约（additionalProperties:{}，键口径见 VoucherQueryService），
 * 前端按文档键防御式读取；voucherTemplateId/currency/rejectReason/附件列表已上报后端补充，
 * 缺键时对应表单项留空降级（不猜测口径）。
 */
type VoucherDetail = Record<string, unknown>;
type VoucherEntryRow = Record<string, unknown>;

function detailString(detail: VoucherDetail, key: string): string | undefined {
  const value = detail[key];
  return value == null ? undefined : String(value);
}

function entryAttrs(row: VoucherEntryRow): Record<string, unknown> {
  const attrs = row.attrs;
  return attrs && typeof attrs === 'object' ? (attrs as Record<string, unknown>) : {};
}

/**
 * 手工凭证录入/重提页（P4·11FE，概要设计 §6.6）：兜底录入——动态表单按凭证表定义渲染、
 * 借贷平衡预检（不平整单拒绝，前端预检 + 后端权威校验）、附件临时上传确认流、保存/重提。
 *
 * 重提模式（12FE 凭证详情跳转 ?voucherId=）：查询凭证详情与分录回填表单，展示三态与驳回原因；
 * 已生效凭证不可直接编辑（只能红冲/回滚，提交禁用）。保存为 POST，重提为 PUT（复位 PENDING 清驳回原因）。
 */
function ManualVoucherEntryPage() {
  const [searchParams] = useSearchParams();
  const voucherIdParam = searchParams.get('voucherId');
  const voucherId = voucherIdParam != null && /^\d+$/.test(voucherIdParam) ? Number(voucherIdParam) : undefined;
  const mode = voucherId != null ? 'resubmit' : 'create';

  const [actionError, setActionError] = useState<ApiError | null>(null);
  const [messageApi, messageContextHolder] = message.useMessage();

  const detailQuery = useQuery({
    queryKey: ['voucherDetail', voucherId, 'manual-resubmit'],
    queryFn: () => httpClient.get<VoucherDetail>(`/api/v1/vouchers/${voucherId}`),
    enabled: voucherId != null,
  });
  const entriesQuery = useQuery({
    queryKey: ['voucherEntries', voucherId, 'manual-resubmit'],
    queryFn: () => httpClient.get<VoucherEntryRow[]>(`/api/v1/vouchers/${voucherId}/entries`),
    enabled: voucherId != null,
  });

  const saveMutation = useMutation({
    mutationFn: (payload: components['schemas']['ManualVoucherSaveRequest']) =>
      mode === 'resubmit'
        ? httpClient.put<components['schemas']['ManualVoucherResponse']>(`/api/v1/vouchers/${voucherId}`, { body: payload })
        : httpClient.post<components['schemas']['ManualVoucherResponse']>('/api/v1/vouchers', { body: payload }),
  });

  const detail = detailQuery.data;
  const reviewStatus = detail ? detailString(detail, 'reviewStatus') : undefined;
  const effectiveStatus = detail ? detailString(detail, 'effectiveStatus') : undefined;
  const rejectReason = detail ? detailString(detail, 'rejectReason') : undefined;
  // 已生效凭证不可直接编辑（只能红冲/回滚，任务包 11）；详情缺键时默认可编辑，由后端权威拦截
  const editable = effectiveStatus !== 'EFFECTIVE';

  /** 分录回填：attrs 保留字段承载行要素（AMOUNT 带符号取绝对值、DIRECTION 为 DR/CR），动态字段进行内表单 */
  const backfill = useMemo<ManualVoucherBackfill | undefined>(() => {
    if (voucherId == null || !detail || !entriesQuery.data) return undefined;
    const lines = entriesQuery.data.map((row) => {
      const attrs = entryAttrs(row);
      const directionRaw = String(attrs.DIRECTION ?? row.direction ?? '');
      const direction =
        directionRaw === 'DEBIT' ? 'DR' : directionRaw === 'CREDIT' ? 'CR' : directionRaw.toUpperCase();
      const amountRaw = String(attrs.AMOUNT ?? row.amount ?? '0');
      const amount = amountRaw.startsWith('-') ? amountRaw.slice(1) : amountRaw;
      const line: Record<string, string | undefined> = {
        subjectCode: String(attrs.SUBJECT ?? row.subjectCode ?? ''),
        direction,
        amount,
        summary: attrs.SUMMARY == null ? undefined : String(attrs.SUMMARY),
      };
      for (const [key, value] of Object.entries(attrs)) {
        if (value != null && !['AMOUNT', 'DIRECTION', 'SUBJECT', 'SUMMARY'].includes(key)) {
          line[key] = String(value);
        }
      }
      return line;
    });
    const attachments = Array.isArray(detail.attachments)
      ? (detail.attachments as Record<string, unknown>[])
          .filter((item) => item?.attachmentId != null)
          .map((item) => ({ attachmentId: Number(item.attachmentId), fileName: String(item.fileName ?? '') }))
      : undefined;
    return {
      voucherTemplateId: detail.voucherTemplateId == null ? undefined : Number(detail.voucherTemplateId),
      accountingDate: detailString(detail, 'accountingDate'),
      currency: detailString(detail, 'currency'),
      summary: detailString(detail, 'summary'),
      lines: lines as ManualVoucherBackfill['lines'],
      attachments,
    };
  }, [voucherId, detail, entriesQuery.data]);

  return (
    <PageShell
      title={mode === 'create' ? '手工凭证录入' : `手工凭证重提 · ${detailString(detail ?? {}, 'voucherNo') ?? `#${voucherId}`}`}
      description="动态表单按凭证表定义渲染；借贷平衡预检（不平整单拒绝）；附件为临时对象，保存时确认绑定。"
    >
      {messageContextHolder}
      {actionError && (
        <div style={{ marginBottom: 16 }}>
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
      {mode === 'resubmit' && detail && (
        <div style={{ marginBottom: 16 }}>
          {/* §8.9 红线：状态只走 StatusTag 字典（复核态 kind=review）；字段 4 个 < 8 不适用多列要求 */}
          <Descriptions
            size="small"
            column={4}
            bordered
            items={[
              { key: 'no', label: '凭证号', children: detailString(detail, 'voucherNo') ?? '—' },
              {
                key: 'review',
                label: '复核状态',
                children: reviewStatus ? <StatusTag status={reviewStatus} kind="review" /> : '—',
              },
              {
                key: 'effective',
                label: '生效状态',
                children: effectiveStatus ? <StatusTag status={effectiveStatus} /> : '—',
              },
              { key: 'date', label: '会计日期', children: detailString(detail, 'accountingDate') ?? '—' },
            ]}
          />
          {reviewStatus === 'REJECTED' && (
            <Alert
              type="warning"
              showIcon
              style={{ marginTop: 8 }}
              message="凭证已被驳回——修改后重提将复位为待复核（PENDING）"
              description={
                rejectReason != null
                  ? `驳回原因：${rejectReason}`
                  : '驳回原因：后端详情响应暂未返回 rejectReason 字段（已上报补齐），请以驳回通知为准'
              }
            />
          )}
        </div>
      )}
      <ManualVoucherForm
        mode={mode}
        submitting={saveMutation.isPending}
        editable={editable}
        backfill={backfill}
        onUploadError={(error) => setActionError(error)}
        onSubmit={async (payload) => {
          setActionError(null);
          try {
            const result = await saveMutation.mutateAsync(payload);
            messageApi.success(
              `${mode === 'create' ? '手工凭证已保存' : '手工凭证已重提'}（待复核 PENDING），凭证号 ${result.voucherNo ?? '—'}`,
              3,
            );
          } catch (error) {
            setActionError(toApiError(error as Error));
            throw error;
          }
        }}
      />
    </PageShell>
  );
}

export default ManualVoucherEntryPage;
