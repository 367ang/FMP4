import { useQuery } from '@tanstack/react-query';
import { Button, DatePicker, Form, Input, Select, Space, Spin, Tag, Typography, Upload, message } from 'antd';
import type { UploadProps } from 'antd';
import dayjs from 'dayjs';
import { useEffect, useMemo, useRef, useState } from 'react';

import { ApiError, httpClient } from '@/api/client';
import type { components } from '@/api/schema';
import AmountText from '@/components/AmountText';
import Panel from '@/components/Panel';

import { amountDifference, isValidPositiveAmount, sumAmounts } from './manualVoucherAmount';

type VoucherTemplateRow = components['schemas']['VoucherTemplateResponse'];
type VoucherTemplateFieldRow = components['schemas']['VoucherTemplateFieldResponse'];
type SubjectTreeNodeRow = components['schemas']['SubjectTreeNode'];

/**
 * 手工凭证动态表单（P4·11FE，概要设计 §6.6；11FE 录入页与 12FE 详情重提共用）。
 *
 * 按凭证表定义渲染分录行动态字段（保留字段口径 AMOUNT/DIRECTION/SUBJECT/SUMMARY 由行要素承载，
 * 其余按字段元数据逐字段渲染进 extraAttrs）；金额一律十进制字符串、右对齐；前端借贷平衡预检
 * （BigInt 按分精确求和，不平禁止提交——权威校验在后端，不平整单拒绝）；附件走临时上传确认流
 * （POST /attachments/temp → PENDING，保存命令携带 attachmentIds 由后端事务内 confirm）。
 *
 * 重提模式（12FE 详情跳转 ?voucherId=）：backfill 由页面从 GET /vouchers/{id} + /entries 构造；
 * note 区展示三态与驳回原因；已生效凭证不可直接编辑（只能红冲/回滚）。
 */
export interface ManualVoucherBackfill {
  voucherTemplateId?: number;
  accountingDate?: string;
  currency?: string;
  summary?: string;
  lines?: ManualLineValues[];
  /** 已绑定附件回显（detail.attachments：id/fileName/sizeBytes）；重提时原样保留于 attachmentIds */
  attachments?: { attachmentId: number; fileName: string }[];
}

interface PendingAttachment {
  uid: string;
  attachmentId: number;
  fileName: string;
}

interface ManualLineValues {
  subjectCode?: string;
  direction?: string;
  amount?: string;
  summary?: string;
  [dynamicFieldCode: string]: string | undefined;
}

interface ManualVoucherFormValues {
  voucherTemplateId?: number;
  accountingDate?: string;
  currency?: string;
  summary?: string;
  lines?: ManualLineValues[];
}

/** 分录要素保留字段（P4-06 裁决口径，服务端构建防绕过，表单不作为动态字段渲染） */
export const RESERVED_LINE_FIELDS = new Set(['AMOUNT', 'DIRECTION', 'SUBJECT', 'SUMMARY']);

/** 行基础键（构造 extraAttrs 时剔除） */
const BASE_LINE_KEYS = new Set(['subjectCode', 'direction', 'amount', 'summary']);

/** 创建命令 requestId 幂等键：优先 crypto.randomUUID，旧环境回退时间戳 + 随机串 */
function generateRequestId(): string {
  if (typeof crypto !== 'undefined' && typeof crypto.randomUUID === 'function') {
    return crypto.randomUUID();
  }
  return `req-${Date.now()}-${Math.random().toString(36).slice(2, 10)}`;
}

function ManualVoucherForm({
  mode,
  submitting,
  editable,
  notice,
  backfill,
  onSubmit,
  onUploadError,
}: {
  /** create=保存（POST /vouchers）；resubmit=编辑重提（PUT /vouchers/{id}，voucherId 由页面处理） */
  mode: 'create' | 'resubmit';
  submitting: boolean;
  /** false=已生效等不可编辑态：禁用提交（只能红冲/回滚） */
  editable: boolean;
  /** 表单顶部提示区（页面传入：三态摘要 / 驳回原因 / 契约缺口降级说明） */
  notice?: React.ReactNode;
  /** 重提回填数据（页面从详情+分录构造）；变化时重填 */
  backfill?: ManualVoucherBackfill;
  /** 表单校验与平衡预检通过后回调；正常返回后表单重置，抛错则保留现场由页面展示错误 */
  onSubmit: (payload: components['schemas']['ManualVoucherSaveRequest']) => Promise<void>;
  /** 临时附件上传失败回调（页面展示完整错误体） */
  onUploadError: (error: ApiError) => void;
}) {
  const [form] = Form.useForm<ManualVoucherFormValues>();
  const [attachments, setAttachments] = useState<PendingAttachment[]>([]);
  const [messageApi, messageContextHolder] = message.useMessage();

  const templateId = Form.useWatch('voucherTemplateId', form);
  const watchedLines = Form.useWatch('lines', form) ?? [];

  // 回填（阶段 2）：页面查询到详情后传入，仅首建/变更时填充
  useEffect(() => {
    if (!backfill) return;
    form.setFieldsValue({
      voucherTemplateId: backfill.voucherTemplateId,
      accountingDate: backfill.accountingDate,
      currency: backfill.currency,
      summary: backfill.summary,
      lines: backfill.lines ?? [],
    });
    if (backfill.attachments?.length) {
      setAttachments(
        backfill.attachments.map((attachment) => ({
          uid: String(attachment.attachmentId),
          attachmentId: attachment.attachmentId,
          fileName: attachment.fileName,
        })),
      );
    }
    // eslint-disable-next-line react-hooks/exhaustive-deps -- 仅在回填数据变化时重填表单
  }, [backfill]);

  // 凭证表按编码搜索（US-23：服务端筛选优先，GET /api/v1/voucher-templates?code= 包含匹配）；
  // 输入防抖 300ms 后重查，避免逐键请求
  const [templateSearch, setTemplateSearch] = useState('');
  const templateSearchTimer = useRef<ReturnType<typeof setTimeout> | undefined>(undefined);
  // 卸载时清理防抖定时器，避免卸载后 300ms 仍 setState
  useEffect(() => () => clearTimeout(templateSearchTimer.current), []);
  const handleTemplateSearch = (keyword: string) => {
    if (templateSearchTimer.current) clearTimeout(templateSearchTimer.current);
    templateSearchTimer.current = setTimeout(() => setTemplateSearch(keyword.trim()), 300);
  };
  // 已选模板缓存：搜索词变化后候选列表收窄，仍回显已选模板的 code+name 标签
  const [selectedTemplate, setSelectedTemplate] = useState<VoucherTemplateRow | null>(null);

  const templatesQuery = useQuery({
    queryKey: ['voucherTemplates', 'manual-entry-options', templateSearch],
    queryFn: () =>
      httpClient.get<{ list?: VoucherTemplateRow[] }>('/api/v1/voucher-templates', {
        query: { page: 1, pageSize: 200, code: templateSearch || undefined },
      }),
    staleTime: 5 * 60_000,
  });
  const fieldsQuery = useQuery({
    queryKey: ['voucherTemplateFields', templateId],
    queryFn: () => httpClient.get<VoucherTemplateFieldRow[]>(`/api/v1/voucher-templates/${templateId}/fields`),
    enabled: templateId != null,
  });
  const subjectsQuery = useQuery({
    queryKey: ['subjects', 'tree', 'manual-entry'],
    queryFn: () => httpClient.get<SubjectTreeNodeRow[]>('/api/v1/subjects/tree'),
    staleTime: 5 * 60_000,
  });

  /**
   * 科目树叶子节点（末级科目才可入分录，后端双重校验）且状态 FROZEN——
   * 科目状态机为 DRAFT/FROZEN/DISABLED（无 ACTIVE），可用科目=已冻结科目
   * （与主数据冻结语义一致，ManualVoucherService 生效校验同口径）。
   */
  // 凭证表候选：仅 FROZEN 可录入；搜索词变化后候选收窄，仍回显已选模板标签
  const templateOptions = useMemo(() => {
    const options = (templatesQuery.data?.list ?? [])
      .filter((template) => template.status === 'FROZEN')
      .map((template) => ({ value: template.id as number, label: `${template.code ?? ''} ${template.name ?? ''}` }));
    if (selectedTemplate && !options.some((option) => option.value === selectedTemplate.id)) {
      options.unshift({ value: selectedTemplate.id as number, label: `${selectedTemplate.code ?? ''} ${selectedTemplate.name ?? ''}` });
    }
    return options;
  }, [templatesQuery.data, selectedTemplate]);

  const subjectOptions = useMemo(() => {
    const leaves: SubjectTreeNodeRow[] = [];
    const walk = (nodes?: SubjectTreeNodeRow[]) => {
      for (const node of nodes ?? []) {
        if (node.children?.length) walk(node.children as SubjectTreeNodeRow[]);
        else if (node.status === 'FROZEN') leaves.push(node);
      }
    };
    walk(subjectsQuery.data as SubjectTreeNodeRow[] | undefined);
    return leaves.map((subject) => ({ value: subject.code ?? '', label: `${subject.code ?? ''} ${subject.name ?? ''}` }));
  }, [subjectsQuery.data]);

  const dynamicFields = useMemo(
    () => (fieldsQuery.data ?? []).filter((field) => !RESERVED_LINE_FIELDS.has(field.fieldCode ?? '')),
    [fieldsQuery.data],
  );

  // 借贷合计（BigInt 按分精确求和，不使用浮点——红线 1）
  const debitTotal = sumAmounts(watchedLines.filter((line) => line?.direction === 'DR').map((line) => line?.amount));
  const creditTotal = sumAmounts(watchedLines.filter((line) => line?.direction === 'CR').map((line) => line?.amount));
  const hasLines = watchedLines.length > 0;
  const balanced = hasLines && debitTotal === creditTotal;

  /** 金额行校验：正数十进制、最多两位小数（镜像后端 scale≤2 与「金额必须为正数」） */
  const amountValidator = {
    validator: (_: unknown, value: string | undefined) =>
      !value || isValidPositiveAmount(value)
        ? Promise.resolve()
        : Promise.reject(new Error('金额须为正数十进制字符串（最多两位小数）')),
  };

  /** 动态字段数值校验：数值合法 + 小数位不超精度（镜像后端 DECIMAL 精度检查） */
  const numericValidator = (field: VoucherTemplateFieldRow) => ({
    validator: (_: unknown, value: string | undefined) => {
      if (!value) return Promise.resolve();
      const trimmed = value.trim();
      if (!/^-?\d+(\.\d+)?$/.test(trimmed)) {
        return Promise.reject(new Error(`${field.fieldName} 须为数值`));
      }
      const scale = (trimmed.split('.')[1] ?? '').length;
      if (field.precision != null && scale > field.precision) {
        return Promise.reject(new Error(`${field.fieldName} 小数位超限（允许 ${field.precision} 位）`));
      }
      return Promise.resolve();
    },
  });

  /** 动态字段控件按字段元数据渲染（CHAR/DECIMAL/NUMBER/DATE/BOOLEAN） */
  const renderDynamicControl = (field: VoucherTemplateFieldRow, namePath: (string | number)[]) => {
    const rules = [
      ...(field.required ? [{ required: true, message: `请输入${field.fieldName ?? field.fieldCode}` }] : []),
    ];
    switch (field.fieldType) {
      case 'DECIMAL':
      case 'NUMBER':
        return (
          <Form.Item style={{ marginBottom: 0 }} key={field.fieldCode} name={namePath} rules={[...rules, numericValidator(field)]}>
            <Input placeholder={field.fieldName ?? field.fieldCode ?? ''} style={{ width: 140 }} />
          </Form.Item>
        );
      case 'DATE':
        return (
          <Form.Item
            style={{ marginBottom: 0 }}
            key={field.fieldCode}
            name={namePath}
            rules={rules}
            normalize={(value: dayjs.Dayjs | null) => (value ? value.format('YYYY-MM-DD') : undefined)}
            getValueProps={(value?: string) => ({ value: value ? dayjs(value) : undefined })}
          >
            <DatePicker format="YYYY-MM-DD" style={{ width: 150 }} />
          </Form.Item>
        );
      case 'BOOLEAN':
        return (
          <Form.Item style={{ marginBottom: 0 }} key={field.fieldCode} name={namePath} rules={rules}>
            <Select
              placeholder={field.fieldName ?? field.fieldCode ?? ''}
              style={{ width: 110 }}
              options={[
                { value: 'true', label: '是' },
                { value: 'false', label: '否' },
              ]}
              allowClear
            />
          </Form.Item>
        );
      default:
        return (
          <Form.Item style={{ marginBottom: 0 }} key={field.fieldCode} name={namePath} rules={rules}>
            <Input placeholder={field.fieldName ?? field.fieldCode ?? ''} maxLength={field.length ?? undefined} style={{ width: 150 }} />
          </Form.Item>
        );
    }
  };

  /** 临时附件上传（确认流第一步：PENDING；保存事务内 confirm，未确认 24h 清理） */
  const uploadRequest: UploadProps['customRequest'] = (options) => {
    const formData = new FormData();
    formData.append('file', options.file as File);
    httpClient
      .upload<{ attachmentId?: number; fileName?: string }>('/api/v1/attachments/temp', formData)
      .then((result) => {
        setAttachments((prev) => [
          ...prev,
          { uid: String(result.attachmentId ?? Date.now()), attachmentId: result.attachmentId as number, fileName: result.fileName ?? '' },
        ]);
        options.onSuccess?.(result);
      })
      .catch((error: Error) => {
        options.onError?.(error);
        onUploadError(
          error instanceof ApiError
            ? error
            : new ApiError(0, { code: 'COMMON_INTERNAL_ERROR', message: error.message }),
        );
      });
  };

  async function handleSubmit() {
    let values: ManualVoucherFormValues;
    try {
      values = await form.validateFields();
    } catch {
      return; // 字段级错误已由表单展示
    }
    const lines = values.lines ?? [];
    if (lines.length === 0) {
      messageApi.error('请至少录入一行分录');
      return;
    }
    if (debitTotal !== creditTotal) {
      messageApi.error('账务不平，保存失败！请调整分录行使借方合计等于贷方合计');
      return;
    }
    const linesPayload = lines.map((line) => {
      const extraAttrs: Record<string, string> = {};
      for (const [key, value] of Object.entries(line)) {
        if (!BASE_LINE_KEYS.has(key) && value !== undefined && value !== '') {
          extraAttrs[key] = value;
        }
      }
      return {
        subjectCode: line.subjectCode as string,
        direction: line.direction as string,
        amount: (line.amount as string).trim(),
        summary: line.summary || undefined,
        extraAttrs: Object.keys(extraAttrs).length > 0 ? extraAttrs : undefined,
      };
    });
    const payload: components['schemas']['ManualVoucherSaveRequest'] = {
      voucherTemplateId: values.voucherTemplateId as number, // required 校验已保证非空
      accountingDate: values.accountingDate as string,
      summary: values.summary as string,
      currency: values.currency || undefined,
      lines: linesPayload,
      attachmentIds: attachments.map((attachment) => attachment.attachmentId),
      requestId: generateRequestId(),
    };
    try {
      await onSubmit(payload);
      form.resetFields();
      setAttachments([]);
    } catch {
      // 保存失败：页面已展示完整错误体（remark/traceId），保留现场供修正重提
    }
  }

  return (
    <Form<ManualVoucherFormValues> form={form} layout="vertical" initialValues={{ accountingDate: dayjs().format('YYYY-MM-DD') }}>
      {messageContextHolder}
      {notice}
      <Panel title="凭证头" padded className="fmp4-form-section">
        <Space wrap size={16}>
          <Form.Item
            label="凭证表"
            name="voucherTemplateId"
            rules={[{ required: true, message: '请选择凭证表' }]}
            extra="仅 FROZEN 凭证表可录入（后端拒绝未生效表）"
          >
            <Select
              showSearch
              placeholder="选择凭证表（可按编码搜索）"
              style={{ width: 240 }}
              loading={templatesQuery.isLoading}
              onSearch={handleTemplateSearch}
              onChange={(value) => {
                // 切换凭证表：已选行字段定义随之变化，清空分录行
                form.setFieldValue('lines', []);
                const hit = (templatesQuery.data?.list ?? []).find((template) => template.id === value);
                if (hit) setSelectedTemplate(hit);
              }}
              options={templateOptions}
            />
          </Form.Item>
          <Form.Item
            label="会计日期"
            name="accountingDate"
            rules={[{ required: true, message: '请选择会计日期' }]}
            getValueProps={(value?: string) => ({ value: value ? dayjs(value) : undefined })}
            normalize={(value: dayjs.Dayjs | null) => (value ? value.format('YYYY-MM-DD') : undefined)}
          >
            <DatePicker format="YYYY-MM-DD" style={{ width: 150 }} />
          </Form.Item>
          <Form.Item label="币种（可选）" name="currency" extra="留空使用默认币种">
            <Input placeholder="如 CNY" style={{ width: 120 }} maxLength={8} />
          </Form.Item>
          <Form.Item label="凭证摘要" name="summary" rules={[{ required: true, message: '请输入凭证摘要' }]} style={{ minWidth: 320 }}>
            <Input placeholder="如 手工补录摊销" maxLength={200} />
          </Form.Item>
        </Space>
      </Panel>

      <Panel
        title="分录行"
        padded
        className="fmp4-form-section"
        extra={
          <Button
            size="small"
            type="dashed"
            disabled={templateId == null}
            onClick={() => form.setFieldValue('lines', [...(form.getFieldValue('lines') ?? []), {}])}
          >
            添加分录行
          </Button>
        }
      >
        <Spin spinning={fieldsQuery.isFetching}>
          {templateId == null && <Typography.Text type="secondary">请先选择凭证表——分录行字段按凭证表定义动态渲染。</Typography.Text>}
          <Form.List name="lines">
            {(fields, { remove }) => (
              <div style={{ display: 'flex', flexDirection: 'column', gap: 8 }}>
                {fields.map((field) => (
                  <div
                    key={field.key}
                    style={{
                      display: 'flex',
                      flexWrap: 'wrap',
                      alignItems: 'flex-start',
                      gap: 12,
                      padding: '8px 12px',
                      border: '1px solid var(--border, #e5e7eb)',
                      borderRadius: 6,
                    }}
                  >
                    <Typography.Text type="secondary" style={{ lineHeight: '32px', width: 44 }}>
                      第 {field.name + 1} 行
                    </Typography.Text>
                    <Form.Item style={{ marginBottom: 0 }} name={[field.name, 'subjectCode']} rules={[{ required: true, message: '请选择科目' }]}>
                      <Select
                        showSearch
                        optionFilterProp="label"
                        placeholder="科目（末级）"
                        style={{ width: 220 }}
                        loading={subjectsQuery.isLoading}
                        options={subjectOptions}
                      />
                    </Form.Item>
                    <Form.Item style={{ marginBottom: 0 }} name={[field.name, 'direction']} rules={[{ required: true, message: '请选方向' }]}>
                      <Select
                        placeholder="方向"
                        style={{ width: 90 }}
                        options={[
                          { value: 'DR', label: 'DR 借' },
                          { value: 'CR', label: 'CR 贷' },
                        ]}
                      />
                    </Form.Item>
                    <Form.Item style={{ marginBottom: 0 }} name={[field.name, 'amount']} rules={[{ required: true, message: '请输入金额' }, amountValidator]}>
                      <Input placeholder="金额（如 100.00）" style={{ width: 140, textAlign: 'right', fontVariantNumeric: 'tabular-nums' }} />
                    </Form.Item>
                    <Form.Item style={{ marginBottom: 0 }} name={[field.name, 'summary']}>
                      <Input placeholder="行摘要（可选）" style={{ width: 160 }} maxLength={200} />
                    </Form.Item>
                    {dynamicFields.map((meta) => renderDynamicControl(meta, [field.name, meta.fieldCode as string]))}
                    <Button type="link" danger size="small" onClick={() => remove(field.name)} style={{ lineHeight: '32px' }}>
                      删除行
                    </Button>
                  </div>
                ))}
              </div>
            )}
          </Form.List>
        </Spin>
        <div style={{ display: 'flex', alignItems: 'center', gap: 16, marginTop: 12 }}>
          <Typography.Text>
            借方合计 <AmountText value={debitTotal} />
          </Typography.Text>
          <Typography.Text>
            贷方合计 <AmountText value={creditTotal} />
          </Typography.Text>
          {!hasLines && <Tag>未录入分录行</Tag>}
          {hasLines && balanced && <Tag color="success">借贷平衡</Tag>}
          {hasLines && !balanced && (
            <Tag color="error">
              账务不平（差额 <AmountText value={amountDifference(debitTotal, creditTotal)} />）——不平整单将被拒绝
            </Tag>
          )}
        </div>
      </Panel>

      <Panel title="附件" padded className="fmp4-form-section">
        <Upload customRequest={uploadRequest} showUploadList={false} multiple={false}>
          <Button size="small">上传附件（临时对象，保存时确认绑定）</Button>
        </Upload>
        {attachments.length > 0 && (
          <ul style={{ margin: '8px 0 0', paddingLeft: 20 }}>
            {attachments.map((attachment) => (
              <li key={attachment.uid}>
                <Typography.Text>{attachment.fileName}</Typography.Text>
                <Button
                  type="link"
                  size="small"
                  danger
                  onClick={() => setAttachments((prev) => prev.filter((item) => item.uid !== attachment.uid))}
                >
                  移除
                </Button>
              </li>
            ))}
          </ul>
        )}
        <Typography.Paragraph type="secondary" style={{ marginBottom: 0, marginTop: 8 }}>
          扩展名/MIME/大小由后端校验（不符返回 422 完整明细）；已上传未确认的临时附件 24h 后由系统清理。
        </Typography.Paragraph>
      </Panel>

      {/* §8.8 表单页：提交按钮吸底（sticky 贴 .fmp4-content-wrap 滚动容器底缘，
          长表单滚动全程可见；负 margin 覆盖 .fmp4-content 左右 28px/底部 40px 内边距，
          背景用 --bg 遮住滚动内容；提交中防重复点击由 loading 承载） */}
      <div
        style={{
          position: 'sticky',
          bottom: 0,
          zIndex: 10,
          margin: '0 -28px -40px',
          padding: '12px 28px',
          background: 'var(--bg)',
          borderTop: '1px solid var(--border)',
        }}
      >
        <Space>
          <Button type="primary" loading={submitting} onClick={handleSubmit} disabled={!editable}>
            {mode === 'create' ? '保存' : '重提保存'}
          </Button>
          <Typography.Text type="secondary">
            {mode === 'create'
              ? '保存后凭证为待复核（PENDING），不进入汇总；复核通过后生效。'
              : editable
                ? '重提后凭证复位为待复核（PENDING）并清驳回原因。'
                : '已生效凭证不可直接编辑（只能红冲/回滚）。'}
          </Typography.Text>
        </Space>
      </div>
    </Form>
  );
}

export default ManualVoucherForm;
