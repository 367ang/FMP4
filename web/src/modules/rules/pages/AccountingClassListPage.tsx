import { useMutation, useQuery, useQueryClient, keepPreviousData } from '@tanstack/react-query';
import {
  Button,
  DatePicker,
  Descriptions,
  Drawer,
  Empty,
  Form,
  Input,
  InputNumber,
  Modal,
  Radio,
  Select,
  Space,
  Spin,
  Table,
  Typography,
  message,
} from 'antd';
import type { TableProps } from 'antd';
import dayjs from 'dayjs';
import type { Dayjs } from 'dayjs';
import { useEffect, useState } from 'react';
import { useSearchParams } from 'react-router-dom';

import { ApiError, httpClient } from '@/api/client';
import type { components } from '@/api/schema';
import ConfirmDangerModal from '@/components/ConfirmDangerModal/ConfirmDangerModal';
import ErrorAlert from '@/components/ErrorAlert';
import { RowAction, RowActions } from '@/components/RowAction';
import PageShell from '@/components/PageShell';
import Panel from '@/components/Panel';
import ServerPagination from '@/components/server-list/ServerPagination';
import { parsePagination } from '@/components/server-list/queryParams';
import { ListEmptyState, TableColumnSettings, useColumnSettings } from '@/components/server-list';
import StatusTag from '@/components/StatusTag';
import ClassPreviewDrawer from '../components/ClassPreviewDrawer';

type AccountingClassRow = components['schemas']['AccountingClassResponse'];
type AccountingRuleRow = components['schemas']['AccountingRuleResponse'];
type AccountingRuleFieldRow = components['schemas']['AccountingRuleFieldResponse'];
type VoucherFieldRow = components['schemas']['VoucherTemplateFieldResponse'];
type ViewColumnRow = components['schemas']['ViewColumn'];
type MappingPage = components['schemas']['PageResponseMappingDefResponse'];
type EventPage = components['schemas']['PageResponseAccountingEventResponse'];
type VoucherTemplatePage = components['schemas']['PageResponseVoucherTemplateResponse'];
type FilterGroupPage = components['schemas']['PageResponseFilterGroupResponse'];

/**
 * 会计分类配置页（P4·03FE，概要设计 §4.1「会计引擎·会计分类与规则」、§4.3 配置器、§5.3 冻结前完整性校验）。
 *
 * 分类绑定身份（所属会计事件/子事件/凭证表）创建后不可变；场景筛选条件组软引用 rule.filter_group
 * （空 = 无条件命中）。分录规则一行 = 一行分录，取值行（凭证表字段 + 取值方式/来源列/映射/常数/符号/拼接顺序）
 * 全部从元数据下拉选择，不手输列名（§4.3）。分类无独立冻结状态（事件级冻结产品抓手，§5.2），
 * 状态仅 DRAFT/DISABLED；停用不再被新执行批选择，历史不受影响。
 */

/** 创建命令的 requestId 幂等键：优先 crypto.randomUUID，旧环境回退时间戳 + 随机串 */
function generateRequestId(): string {
  if (typeof crypto !== 'undefined' && typeof crypto.randomUUID === 'function') {
    return crypto.randomUUID();
  }
  return `req-${Date.now()}-${Math.random().toString(36).slice(2, 10)}`;
}

/** 统一错误体 → 页面级 ApiError（非 ApiError 的异常兜底包装） */
function toApiError(error: Error): ApiError {
  return error instanceof ApiError
    ? error
    : new ApiError(0, { code: 'COMMON_INTERNAL_ERROR', message: error.message });
}

/** antd Table 排序方向（rc-table SortOrder 的表头激活子集） */
type AntdSortOrder = 'ascend' | 'descend';

/** 排序白名单（契约 GET /api/v1/accounting-classes，ADR-0010）：页面仅发送白名单键；rowVersion/updatedAt 无对应列，仅兜底脏 URL */
type AccountingClassSortField = 'code' | 'name' | 'status' | 'rowVersion' | 'updatedAt';

const ACCOUNTING_CLASS_SORT_FIELDS = new Set<string>(['code', 'name', 'status', 'rowVersion', 'updatedAt']);

/** 列设置元数据（《规范》§8.4）：主标识列（编码）与操作列不可隐藏；须与下方 columns 的列集合保持同步 */
const ACCOUNTING_CLASS_COLUMN_META = [
  { key: 'code', title: '编码', alwaysVisible: true },
  { key: 'name', title: '名称' },
  { key: 'accountingEventId', title: '所属事件' },
  { key: 'subEvent', title: '子事件' },
  { key: 'voucherTemplate', title: '凭证表' },
  { key: 'status', title: '状态' },
  { key: 'period', title: '有效期' },
  { key: 'actions', title: '操作', alwaysVisible: true },
] as const;

function pageAccountingClasses(params: {
  code?: string;
  name?: string;
  page?: number;
  pageSize?: number;
  sortField?: AccountingClassSortField;
  sortOrder?: 'asc' | 'desc';
}): Promise<components['schemas']['PageResponseAccountingClassResponse']> {
  return httpClient.get<components['schemas']['PageResponseAccountingClassResponse']>('/api/v1/accounting-classes', {
    query: params,
  });
}

function createAccountingClass(payload: components['schemas']['AccountingClassCreateRequest']): Promise<AccountingClassRow> {
  return httpClient.post<AccountingClassRow>('/api/v1/accounting-classes', { body: payload });
}

function updateAccountingClass(id: number, payload: components['schemas']['AccountingClassUpdateRequest']): Promise<AccountingClassRow> {
  return httpClient.put<AccountingClassRow>(`/api/v1/accounting-classes/${id}`, { body: payload });
}

function deleteAccountingClass(id: number): Promise<undefined> {
  return httpClient.delete<undefined>(`/api/v1/accounting-classes/${id}`);
}

/** 停用（disable=true）/恢复（false） */
function setAccountingClassStatus(id: number, disable: boolean): Promise<undefined> {
  return httpClient.post<undefined>(`/api/v1/accounting-classes/${id}/status`, { query: { disable } });
}

function copyAccountingClass(id: number): Promise<AccountingClassRow> {
  return httpClient.post<AccountingClassRow>(`/api/v1/accounting-classes/${id}/copy`);
}

function validateAccountingClass(id: number): Promise<components['schemas']['AccountingEventValidationResponse']> {
  return httpClient.post<components['schemas']['AccountingEventValidationResponse']>(`/api/v1/accounting-classes/${id}/validate`);
}

function fetchClassDetail(id: number): Promise<AccountingClassRow> {
  return httpClient.get<AccountingClassRow>(`/api/v1/accounting-classes/${id}`);
}

function fetchRules(classId: number): Promise<AccountingRuleRow[]> {
  return httpClient.get<AccountingRuleRow[]>(`/api/v1/accounting-classes/${classId}/rules`);
}

function addRule(classId: number, payload: components['schemas']['AccountingRuleRequest']): Promise<AccountingRuleRow> {
  return httpClient.post<AccountingRuleRow>(`/api/v1/accounting-classes/${classId}/rules`, { body: payload });
}

function updateRule(classId: number, ruleId: number, payload: components['schemas']['AccountingRuleRequest']): Promise<AccountingRuleRow> {
  return httpClient.put<AccountingRuleRow>(`/api/v1/accounting-classes/${classId}/rules/${ruleId}`, { body: payload });
}

function deleteRule(classId: number, ruleId: number): Promise<undefined> {
  return httpClient.delete<undefined>(`/api/v1/accounting-classes/${classId}/rules/${ruleId}`);
}

function copyRule(classId: number, ruleId: number): Promise<AccountingRuleRow> {
  return httpClient.post<AccountingRuleRow>(`/api/v1/accounting-classes/${classId}/rules/${ruleId}/copy`);
}

function setRuleStatus(classId: number, ruleId: number, disable: boolean): Promise<undefined> {
  return httpClient.post<undefined>(`/api/v1/accounting-classes/${classId}/rules/${ruleId}/status`, { query: { disable } });
}

function fetchRuleFields(classId: number, ruleId: number): Promise<AccountingRuleFieldRow[]> {
  return httpClient.get<AccountingRuleFieldRow[]>(`/api/v1/accounting-classes/${classId}/rules/${ruleId}/fields`);
}

function addRuleField(
  classId: number,
  ruleId: number,
  payload: components['schemas']['AccountingRuleFieldRequest'],
): Promise<AccountingRuleFieldRow> {
  return httpClient.post<AccountingRuleFieldRow>(`/api/v1/accounting-classes/${classId}/rules/${ruleId}/fields`, {
    body: payload,
  });
}

function updateRuleField(
  classId: number,
  ruleId: number,
  fieldId: number,
  payload: components['schemas']['AccountingRuleFieldRequest'],
): Promise<AccountingRuleFieldRow> {
  return httpClient.put<AccountingRuleFieldRow>(`/api/v1/accounting-classes/${classId}/rules/${ruleId}/fields/${fieldId}`, {
    body: payload,
  });
}

function deleteRuleField(classId: number, ruleId: number, fieldId: number): Promise<undefined> {
  return httpClient.delete<undefined>(`/api/v1/accounting-classes/${classId}/rules/${ruleId}/fields/${fieldId}`);
}

function fetchEvents(): Promise<EventPage> {
  return httpClient.get<EventPage>('/api/v1/accounting-events', { query: { page: 1, pageSize: 200 } });
}

function fetchEventSources(): Promise<components['schemas']['PageResponseEventSourceResponse']> {
  return httpClient.get<components['schemas']['PageResponseEventSourceResponse']>('/api/v1/event-sources', {
    query: { page: 1, pageSize: 200 },
  });
}

/** 来源逻辑视图列元数据（取值行来源字段下拉） */
function fetchViewColumns(baseView: string): Promise<ViewColumnRow[]> {
  return httpClient.get<ViewColumnRow[]>('/api/v1/accounting-events/view-columns', { query: { baseView } });
}

function fetchVoucherTemplates(): Promise<VoucherTemplatePage> {
  return httpClient.get<VoucherTemplatePage>('/api/v1/voucher-templates', { query: { page: 1, pageSize: 200 } });
}

/** 凭证表字段行（取值行 voucherFieldCode 下拉） */
function fetchVoucherFields(templateId: number): Promise<VoucherFieldRow[]> {
  return httpClient.get<VoucherFieldRow[]>(`/api/v1/voucher-templates/${templateId}/fields`);
}

function fetchMappings(): Promise<MappingPage> {
  return httpClient.get<MappingPage>('/api/v1/mappings', { query: { page: 1, pageSize: 200 } });
}

function fetchFilterGroups(): Promise<FilterGroupPage> {
  return httpClient.get<FilterGroupPage>('/api/v1/filter-groups', { query: { page: 1, pageSize: 200 } });
}

/** 有效期统一 [effectiveFrom, effectiveTo)，空失效日表示长期有效（概要设计 §5.2） */
function periodText(row: { effectiveFrom?: string | null; effectiveTo?: string | null }): string {
  const from = row.effectiveFrom ?? '—';
  const to = row.effectiveTo ? `, ${row.effectiveTo})` : ', ∞)';
  return `[${from}${to}`;
}

function toRange(row: { effectiveFrom?: string | null; effectiveTo?: string | null }): [Dayjs, Dayjs | null] | undefined {
  if (!row.effectiveFrom) return undefined;
  return [dayjs(row.effectiveFrom), row.effectiveTo ? dayjs(row.effectiveTo) : null];
}

/** 取值方式文案（契约 valueMethod：SOURCE_FIELD/MAPPING/CONSTANT） */
const VALUE_METHOD_LABELS: Record<string, string> = {
  SOURCE_FIELD: '来源字段',
  MAPPING: '映射',
  CONSTANT: '常数',
};

interface CreateFormValues {
  code: string;
  name: string;
  description?: string;
  accountingEventId?: number;
  subEventId?: number;
  voucherTemplateId?: number;
  filterGroupId?: number;
  effectiveRange?: [Dayjs | null, Dayjs | null] | null;
}

interface HeadFormValues {
  name: string;
  description?: string;
  filterGroupId?: number;
  effectiveRange?: [Dayjs | null, Dayjs | null] | null;
}

interface RuleFormValues {
  code: string;
  name: string;
  description?: string;
  filterGroupId?: number;
  displayOrder?: number;
  effectiveRange?: [Dayjs | null, Dayjs | null] | null;
}

interface FieldFormValues {
  voucherFieldCode?: string;
  valueMethod: string;
  sourceField?: string;
  mappingDefId?: number;
  constantValue?: string;
  symbol?: string;
  concatOrder?: number;
}

/** 编辑抽屉状态：分类行 + 规则列表 + 规则字段行缓存（按需加载） */
interface EditorState {
  classRow: AccountingClassRow;
  rules: AccountingRuleRow[];
  fieldRowsByRule: Record<number, AccountingRuleFieldRow[]>;
}

function AccountingClassListPage() {
  const [searchParams, setSearchParams] = useSearchParams();
  const codeLike = searchParams.get('code') ?? '';
  const nameLike = searchParams.get('name') ?? '';
  const { page, pageSize } = parsePagination(searchParams);
  // 排序状态进 URL（§8.3 / ADR-0010）：非法值视为未排序（页面只发白名单键，此处兜底脏 URL）
  const sortFieldParam = searchParams.get('sortField');
  const sortField =
    sortFieldParam && ACCOUNTING_CLASS_SORT_FIELDS.has(sortFieldParam)
      ? (sortFieldParam as AccountingClassSortField)
      : undefined;
  const sortOrderParam = searchParams.get('sortOrder');
  const sortOrder = sortOrderParam === 'asc' || sortOrderParam === 'desc' ? sortOrderParam : undefined;
  // 列设置偏好（§8.4）：localStorage 键 fmp4-cols.accounting-classes，脏数据/超集安全回退全显
  const { hiddenKeys, toggleColumn, resetToDefault } = useColumnSettings(
    'accounting-classes',
    ACCOUNTING_CLASS_COLUMN_META,
  );

  const [createOpen, setCreateOpen] = useState(false);
  const [editorState, setEditorState] = useState<EditorState | null>(null);
  const [editorLoading, setEditorLoading] = useState(false);
  const [previewFor, setPreviewFor] = useState<AccountingClassRow | null>(null);
  const [deleteFor, setDeleteFor] = useState<AccountingClassRow | null>(null);
  const [statusFor, setStatusFor] = useState<{ row: AccountingClassRow; disable: boolean } | null>(null);
  const [ruleModal, setRuleModal] = useState<{ mode: 'create' | 'edit'; initial?: AccountingRuleRow } | null>(null);
  const [fieldModal, setFieldModal] = useState<{ rule: AccountingRuleRow; mode: 'create' | 'edit'; initial?: AccountingRuleFieldRow } | null>(null);
  const [deleteRuleFor, setDeleteRuleFor] = useState<AccountingRuleRow | null>(null);
  const [deleteFieldFor, setDeleteFieldFor] = useState<{ rule: AccountingRuleRow; field: AccountingRuleFieldRow } | null>(null);
  const [validation, setValidation] = useState<{ label: string; errors: string[] } | null>(null);
  const [actionError, setActionError] = useState<ApiError | null>(null);
  const [createForm] = Form.useForm<CreateFormValues>();
  const [headForm] = Form.useForm<HeadFormValues>();
  const [ruleForm] = Form.useForm<RuleFormValues>();
  const [fieldForm] = Form.useForm<FieldFormValues>();
  const queryClient = useQueryClient();
  const [messageApi, messageContextHolder] = message.useMessage();

  const listQuery = useQuery({
    queryKey: ['accountingClasses', codeLike, nameLike, page, pageSize, sortField, sortOrder],
    queryFn: () =>
      pageAccountingClasses({
        code: codeLike || undefined,
        name: nameLike || undefined,
        page,
        pageSize,
        sortField,
        sortOrder,
      }),
    placeholderData: keepPreviousData,
  });

  const listRows = listQuery.data?.list ?? [];
  // 空态两态判定（§8.6）：仅 code/name 属筛选条件（page/pageSize/sortField 不算）
  const hasFilter = codeLike !== '' || nameLike !== '';

  // 下拉数据源（事件/凭证表/映射/筛选组；编辑与新建共用）
  const eventsQuery = useQuery({ queryKey: ['accountingEvents', 'all-options'], queryFn: fetchEvents, staleTime: 5 * 60_000 });
  const voucherTemplatesQuery = useQuery({
    queryKey: ['voucherTemplates', 'all-options'],
    queryFn: fetchVoucherTemplates,
    staleTime: 5 * 60_000,
  });
  const mappingsQuery = useQuery({ queryKey: ['mappings', 'all-options'], queryFn: fetchMappings, staleTime: 5 * 60_000 });
  const filterGroupsQuery = useQuery({
    queryKey: ['filterGroups', 'all-options'],
    queryFn: fetchFilterGroups,
    staleTime: 5 * 60_000,
  });

  const classRow = editorState?.classRow ?? null;

  // 来源逻辑视图（取值行 sourceField 下拉数据源）：事件契约无 baseView，经 eventSourceId 从事件来源解析
  const eventSourcesQuery = useQuery({ queryKey: ['eventSources', 'all-options'], queryFn: fetchEventSources, staleTime: 5 * 60_000 });
  const sourceViewBase = classRow
    ? (eventSourcesQuery.data?.list ?? []).find(
        (source) =>
          source.id ===
          (eventsQuery.data?.list ?? []).find((event) => event.id === classRow.accountingEventId)?.eventSourceId,
      )
    : undefined;
  const editorViewColumnsQuery = useQuery({
    queryKey: ['accountingEventViewColumns', sourceViewBase?.baseView, 'class-editor'],
    queryFn: () => fetchViewColumns(sourceViewBase?.baseView as string),
    enabled: !!sourceViewBase?.baseView,
  });

  /** 取值行 voucherFieldCode 下拉（分类绑定凭证表的字段行） */
  const voucherFieldsQuery = useQuery({
    queryKey: ['voucherTemplateFields', classRow?.voucherTemplateId],
    queryFn: () => fetchVoucherFields(classRow?.voucherTemplateId as number),
    enabled: classRow !== null && classRow.voucherTemplateId != null,
  });

  const createMutation = useMutation({
    mutationFn: createAccountingClass,
    onSuccess: (created) => {
      messageApi.success('会计分类已创建，请继续配置分录规则', 2);
      setCreateOpen(false);
      setActionError(null);
      createForm.resetFields();
      queryClient.invalidateQueries({ queryKey: ['accountingClasses'] });
      openEditor(created);
    },
    onError: (error: Error) => setActionError(toApiError(error)),
  });

  const saveMutation = useMutation({
    mutationFn: saveEditor,
    onSuccess: async () => {
      messageApi.success('会计分类已保存', 1);
      setEditorState(null);
      setActionError(null);
      queryClient.invalidateQueries({ queryKey: ['accountingClasses'] });
    },
    onError: (error: Error) => setActionError(toApiError(error)),
  });

  const deleteMutation = useMutation({
    mutationFn: deleteAccountingClass,
    onSuccess: () => {
      messageApi.success('会计分类已删除', 1);
      setActionError(null);
      queryClient.invalidateQueries({ queryKey: ['accountingClasses'] });
    },
    onError: (error: Error) => setActionError(toApiError(error)),
  });

  const statusMutation = useMutation({
    mutationFn: (target: { id: number; disable: boolean }) => setAccountingClassStatus(target.id, target.disable),
    onSuccess: (_, target) => {
      messageApi.success(target.disable ? '分类已停用（不再被新执行批选择）' : '分类已恢复', 2);
      setStatusFor(null);
      setActionError(null);
      queryClient.invalidateQueries({ queryKey: ['accountingClasses'] });
    },
    onError: (error: Error) => setActionError(toApiError(error)),
  });

  const copyMutation = useMutation({
    mutationFn: copyAccountingClass,
    onSuccess: (copied) => {
      messageApi.success(`已复制为新草稿「${copied.code ?? ''}」`, 2);
      setActionError(null);
      queryClient.invalidateQueries({ queryKey: ['accountingClasses'] });
    },
    onError: (error: Error) => setActionError(toApiError(error)),
  });

  const validateMutation = useMutation({
    mutationFn: (row: AccountingClassRow) => validateAccountingClass(row.id as number),
    onSuccess: (result, row) => {
      if (result.valid) {
        setValidation(null);
        messageApi.success('冻结前校验通过', 2);
      } else {
        setValidation({ label: row.code ?? '', errors: result.errors ?? [] });
      }
    },
    onError: (error: Error) => setActionError(toApiError(error)),
  });

  const ruleSaveMutation = useMutation({
    mutationFn: saveRule,
    onSuccess: async () => {
      messageApi.success(ruleModal?.mode === 'create' ? '分录规则已添加' : '分录规则已保存', 1);
      setRuleModal(null);
      setActionError(null);
      if (editorState?.classRow.id != null) await refreshEditorRules(editorState.classRow.id);
    },
    onError: (error: Error) => setActionError(toApiError(error)),
  });

  const ruleDeleteMutation = useMutation({
    mutationFn: (rule: AccountingRuleRow) => deleteRule(classRow?.id as number, rule.id as number),
    onSuccess: async () => {
      messageApi.success('分录规则已删除', 1);
      setDeleteRuleFor(null);
      if (editorState?.classRow.id != null) await refreshEditorRules(editorState.classRow.id);
    },
    onError: (error: Error) => setActionError(toApiError(error)),
  });

  const ruleCopyMutation = useMutation({
    mutationFn: (rule: AccountingRuleRow) => copyRule(classRow?.id as number, rule.id as number),
    onSuccess: async (copied) => {
      messageApi.success(`规则已复制「${copied.code ?? ''}」`, 2);
      if (editorState?.classRow.id != null) await refreshEditorRules(editorState.classRow.id);
    },
    onError: (error: Error) => setActionError(toApiError(error)),
  });

  const ruleStatusMutation = useMutation({
    mutationFn: (target: { rule: AccountingRuleRow; disable: boolean }) =>
      setRuleStatus(classRow?.id as number, target.rule.id as number, target.disable),
    onSuccess: async (_, target) => {
      messageApi.success(target.disable ? '规则已停用' : '规则已恢复', 1);
      if (editorState?.classRow.id != null) await refreshEditorRules(editorState.classRow.id);
    },
    onError: (error: Error) => setActionError(toApiError(error)),
  });

  const fieldSaveMutation = useMutation({
    mutationFn: saveRuleField,
    onSuccess: async () => {
      messageApi.success(fieldModal?.mode === 'create' ? '取值行已添加' : '取值行已保存', 1);
      setFieldModal(null);
      setActionError(null);
      if (editorState?.classRow.id != null && fieldModal?.rule.id != null) {
        await refreshRuleFields(fieldModal.rule.id);
      }
    },
    onError: (error: Error) => setActionError(toApiError(error)),
  });

  const fieldDeleteMutation = useMutation({
    mutationFn: (target: { rule: AccountingRuleRow; field: AccountingRuleFieldRow }) =>
      deleteRuleField(classRow?.id as number, target.rule.id as number, target.field.id as number),
    onSuccess: async (_, target) => {
      messageApi.success('取值行已删除', 1);
      setDeleteFieldFor(null);
      await refreshRuleFields(target.rule.id as number);
    },
    onError: (error: Error) => setActionError(toApiError(error)),
  });

  async function openEditor(row: AccountingClassRow) {
    setActionError(null);
    setEditorLoading(true);
    try {
      const [detail, rules] = await Promise.all([fetchClassDetail(row.id as number), fetchRules(row.id as number)]);
      setEditorState({ classRow: detail, rules, fieldRowsByRule: {} });
    } catch (error) {
      setActionError(toApiError(error as Error));
    } finally {
      setEditorLoading(false);
    }
  }

  async function refreshEditorRules(classId: number) {
    try {
      const rules = await fetchRules(classId);
      setEditorState((prev) => (prev ? { ...prev, rules, fieldRowsByRule: {} } : prev));
    } catch (error) {
      setActionError(toApiError(error as Error));
    }
    queryClient.invalidateQueries({ queryKey: ['accountingClasses'] });
  }

  async function refreshRuleFields(ruleId: number) {
    if (editorState?.classRow.id == null) return;
    try {
      const fields = await fetchRuleFields(editorState.classRow.id, ruleId);
      setEditorState((prev) =>
        prev ? { ...prev, fieldRowsByRule: { ...prev.fieldRowsByRule, [ruleId]: fields } } : prev,
      );
    } catch (error) {
      setActionError(toApiError(error as Error));
    }
  }

  /** 分类保存：仅名称/描述/筛选组/有效期（绑定身份不可变），携带 rowVersion 乐观锁 */
  async function saveEditor(head: HeadFormValues): Promise<void> {
    const row = classRow;
    if (!row) return;
    const effectiveFrom = head.effectiveRange?.[0]?.format('YYYY-MM-DD');
    if (!effectiveFrom) throw new Error('请选择生效日期');
    await updateAccountingClass(row.id as number, {
      name: head.name,
      description: head.description,
      filterGroupId: head.filterGroupId ?? undefined,
      effectiveFrom,
      effectiveTo: head.effectiveRange?.[1]?.format('YYYY-MM-DD') ?? undefined,
      rowVersion: row.rowVersion ?? 0,
    });
  }

  /** 规则保存：一行分录的头信息 */
  async function saveRule(values: RuleFormValues): Promise<void> {
    if (!classRow || !ruleModal) return;
    const effectiveFrom = values.effectiveRange?.[0]?.format('YYYY-MM-DD');
    if (!effectiveFrom) throw new Error('请选择生效日期');
    const payload: components['schemas']['AccountingRuleRequest'] = {
      code: values.code,
      name: values.name,
      description: values.description,
      filterGroupId: values.filterGroupId ?? undefined,
      displayOrder: values.displayOrder ?? 0,
      effectiveFrom,
      effectiveTo: values.effectiveRange?.[1]?.format('YYYY-MM-DD') ?? undefined,
      requestId: ruleModal.mode === 'create' ? generateRequestId() : undefined,
    };
    if (ruleModal.mode === 'create') {
      await addRule(classRow.id as number, payload);
    } else {
      await updateRule(classRow.id as number, ruleModal.initial?.id as number, payload);
    }
  }

  /** 取值行保存：按取值方式构造（SOURCE_FIELD/MAPPING/CONSTANT 三选一） */
  async function saveRuleField(values: FieldFormValues): Promise<void> {
    if (!classRow || !fieldModal) return;
    const payload: components['schemas']['AccountingRuleFieldRequest'] = {
      voucherFieldCode: values.voucherFieldCode as string,
      valueMethod: values.valueMethod,
      sourceField: values.valueMethod === 'SOURCE_FIELD' ? values.sourceField : undefined,
      mappingDefId: values.valueMethod === 'MAPPING' ? values.mappingDefId : undefined,
      constantValue: values.valueMethod === 'CONSTANT' ? values.constantValue : undefined,
      symbol: values.symbol ?? undefined,
      concatOrder: values.concatOrder ?? 0,
    };
    if (fieldModal.mode === 'create') {
      await addRuleField(classRow.id as number, fieldModal.rule.id as number, payload);
    } else {
      await updateRuleField(classRow.id as number, fieldModal.rule.id as number, fieldModal.initial?.id as number, payload);
    }
  }

  // 编辑抽屉打开后回填头表单
  useEffect(() => {
    if (classRow) {
      headForm.setFieldsValue({
        name: classRow.name,
        description: classRow.description ?? undefined,
        filterGroupId: classRow.filterGroupId ?? undefined,
        effectiveRange: toRange(classRow),
      });
    }
  }, [classRow, headForm]);

  // 规则 Modal 打开后回填
  useEffect(() => {
    if (!ruleModal) return;
    if (ruleModal.mode === 'edit' && ruleModal.initial) {
      ruleForm.setFieldsValue({
        code: ruleModal.initial.code,
        name: ruleModal.initial.name,
        description: ruleModal.initial.description ?? undefined,
        filterGroupId: ruleModal.initial.filterGroupId ?? undefined,
        displayOrder: ruleModal.initial.displayOrder,
        effectiveRange: toRange(ruleModal.initial),
      });
    } else {
      ruleForm.resetFields();
    }
  }, [ruleModal, ruleForm]);

  // 字段行 Modal 打开后回填
  useEffect(() => {
    if (!fieldModal) return;
    if (fieldModal.mode === 'edit' && fieldModal.initial) {
      fieldForm.setFieldsValue({
        voucherFieldCode: fieldModal.initial.voucherFieldCode,
        valueMethod: fieldModal.initial.valueMethod ?? 'SOURCE_FIELD',
        sourceField: fieldModal.initial.sourceField ?? undefined,
        mappingDefId: fieldModal.initial.mappingDefId ?? undefined,
        constantValue: fieldModal.initial.constantValue ?? undefined,
        symbol: fieldModal.initial.symbol ?? undefined,
        concatOrder: fieldModal.initial.concatOrder,
      });
    } else {
      fieldForm.resetFields();
      fieldForm.setFieldsValue({ valueMethod: 'SOURCE_FIELD', concatOrder: 0 });
    }
  }, [fieldModal, fieldForm]);

  const handleSearch = (values: { code?: string; name?: string }) => {
    // 查询按表单条件重算：排序上下文保留、页码归 1（§8.7）
    const next = new URLSearchParams(searchParams);
    const code = (values.code ?? '').trim();
    const name = (values.name ?? '').trim();
    if (code) next.set('code', code);
    else next.delete('code');
    if (name) next.set('name', name);
    else next.delete('name');
    next.delete('page');
    setSearchParams(next);
  };

  // 重置口径（§8.3 D-R1，无期间配置页）：清空全部条件 + 页码归 1 + 自动查询——
  // 条件/排序/分页全部由 URL 驱动，setSearchParams 置空即触发 useQuery 重查
  const handleReset = () => {
    setSearchParams(new URLSearchParams());
  };

  const openCreate = () => {
    setActionError(null);
    setCreateOpen(true);
  };

  /** 白名单列的排序三态配置（§8.4 / ADR-0010）：受控 sortOrder 由 URL 反推，刷新后排序态完整恢复 */
  const sortProps = (field: AccountingClassSortField) => ({
    sorter: true as const,
    sortDirections: ['ascend', 'descend'] as AntdSortOrder[],
    sortOrder: (sortField === field ? (sortOrder === 'desc' ? 'descend' : 'ascend') : null) as AntdSortOrder | null,
  });

  const handleTableChange: TableProps<AccountingClassRow>['onChange'] = (pagination, filters, sorter) => {
    // 排序三态写入 URL（§8.4 / ADR-0010）：ascend→asc、descend→desc、取消→清两参；排序变更页码归 1（§8.7）
    void pagination;
    void filters;
    const next = new URLSearchParams(searchParams);
    const active = Array.isArray(sorter) ? sorter[0] : sorter;
    const field =
      typeof active?.field === 'string' && ACCOUNTING_CLASS_SORT_FIELDS.has(active.field) ? active.field : undefined;
    if (field && active?.order === 'ascend') {
      next.set('sortField', field);
      next.set('sortOrder', 'asc');
    } else if (field && active?.order === 'descend') {
      next.set('sortField', field);
      next.set('sortOrder', 'desc');
    } else {
      next.delete('sortField');
      next.delete('sortOrder');
    }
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

  const handleCreate = (values: CreateFormValues) => {
    const effectiveFrom = values.effectiveRange?.[0]?.format('YYYY-MM-DD');
    if (!effectiveFrom) {
      messageApi.error('请选择生效日期');
      return;
    }
    createMutation.mutate({
      code: values.code,
      name: values.name,
      description: values.description,
      accountingEventId: values.accountingEventId as number,
      subEventId: values.subEventId as number,
      voucherTemplateId: values.voucherTemplateId as number,
      filterGroupId: values.filterGroupId ?? undefined,
      effectiveFrom,
      effectiveTo: values.effectiveRange?.[1]?.format('YYYY-MM-DD') ?? undefined,
      requestId: generateRequestId(),
    });
  };

  const handleSave = async () => {
    try {
      const head = await headForm.validateFields();
      saveMutation.mutate(head);
    } catch {
      // 表单校验失败时 AntD 已在表单内展示错误
    }
  };

  const eventLabel = (eventId?: number) => {
    const event = (eventsQuery.data?.list ?? []).find((item) => item.id === eventId);
    return event ? `${event.code ?? ''} ${event.name ?? ''}` : eventId ?? '—';
  };

  const subEventLabel = (classItem: AccountingClassRow) => {
    const event = (eventsQuery.data?.list ?? []).find((item) => item.id === classItem.accountingEventId);
    const sub = (event?.subEvents ?? []).find((item) => item.id === classItem.subEventId);
    return sub?.name ?? classItem.subEventId ?? '—';
  };

  const voucherTemplateLabel = (templateId?: number) => {
    const template = (voucherTemplatesQuery.data?.list ?? []).find((item) => item.id === templateId);
    return template ? `${template.code ?? ''} ${template.name ?? ''}` : templateId ?? '—';
  };

  const columns: TableProps<AccountingClassRow>['columns'] = [
    {
      title: '编码',
      dataIndex: 'code',
      key: 'code',
      width: 190,
      ...sortProps('code'),
      // 编码类一键复制（§8.4）
      render: (value: string | undefined) => <Typography.Text copyable>{value}</Typography.Text>,
    },
    { title: '名称', dataIndex: 'name', key: 'name', width: 170, ...sortProps('name') },
    { title: '所属事件', dataIndex: 'accountingEventId', key: 'accountingEventId', width: 200, render: eventLabel },
    { title: '子事件', key: 'subEvent', width: 150, render: (_, row) => subEventLabel(row) },
    { title: '凭证表', key: 'voucherTemplate', width: 170, render: (_, row) => voucherTemplateLabel(row.voucherTemplateId) },
    {
      title: '状态',
      dataIndex: 'status',
      key: 'status',
      width: 90,
      // 状态列居中对齐（§8.4）
      align: 'center',
      ...sortProps('status'),
      render: (status: string | undefined) => <StatusTag status={status ?? ''} />,
    },
    { title: '有效期', key: 'period', width: 200, render: (_, row) => periodText(row) },
    {
      // 列设置齿轮置于操作列表头内居右（§8.4，2026-12-13 用户验收修订）：偏好持久化 fmp4-cols.accounting-classes
      title: (
        <span className="fmp4-col-head-actions">
          操作
          <TableColumnSettings
            options={ACCOUNTING_CLASS_COLUMN_META}
            hiddenKeys={hiddenKeys}
            onToggle={toggleColumn}
            onResetToDefault={resetToDefault}
          />
        </span>
      ),
      key: 'actions',
      /* 操作列固定宽度防换行（§8.4 增补）：按 5 个行按钮估宽 */
      width: 300,
      // 操作列固定右侧（§8.4），配合 scroll.x
      fixed: 'right',
      render: (_, row) => (
        <RowActions>
          {row.status === 'DRAFT' && (
            <RowAction
              tone="edit"
              onClick={() => {
                setActionError(null);
                openEditor(row);
              }}
            >
              编辑
            </RowAction>
          )}
          {row.status === 'DRAFT' && (
            <RowAction onClick={() => validateMutation.mutate(row)}>
              校验
            </RowAction>
          )}
          <RowAction
            onClick={() => {
              setActionError(null);
              setPreviewFor(row);
            }}
          >
            样本预览
          </RowAction>
          {row.status === 'DRAFT' && (
            <RowAction tone="edit" onClick={() => copyMutation.mutate(row.id as number)}>
              复制
            </RowAction>
          )}
          {row.status === 'DRAFT' && (
            <RowAction
              tone="danger"
              onClick={() => {
                setActionError(null);
                setStatusFor({ row, disable: true });
              }}
            >
              停用
            </RowAction>
          )}
          {row.status === 'DISABLED' && (
            <RowAction
              tone="edit"
              onClick={() => {
                setActionError(null);
                setStatusFor({ row, disable: false });
              }}
            >
              恢复
            </RowAction>
          )}
          {row.status === 'DRAFT' && (
            <RowAction
              tone="danger"
              onClick={() => {
                setActionError(null);
                setDeleteFor(row);
              }}
            >
              删除
            </RowAction>
          )}
        </RowActions>
      ),
    },
  ];

  // 列设置过滤（§8.4）：以 hiddenKeys 过滤传入 Table 的 columns
  const tableColumns = columns.filter((c) => !hiddenKeys.has(String(c.key)));

  /** 规则字段行展示表格（规则展开行内） */
  const fieldColumnsOf = (rule: AccountingRuleRow): TableProps<AccountingRuleFieldRow>['columns'] => [
    { title: '凭证表字段', dataIndex: 'voucherFieldCode', key: 'voucherFieldCode', width: 130 },
    {
      title: '取值方式',
      dataIndex: 'valueMethod',
      key: 'valueMethod',
      width: 90,
      render: (value: string | undefined) => VALUE_METHOD_LABELS[value ?? ''] ?? value ?? '—',
    },
    { title: '来源视图列', dataIndex: 'sourceField', key: 'sourceField', width: 130, render: (v: string | undefined) => v ?? '—' },
    {
      title: '映射',
      dataIndex: 'mappingDefId',
      key: 'mappingDefId',
      width: 170,
      render: (v: number | undefined) => {
        if (v == null) return '—';
        const mapping = (mappingsQuery.data?.list ?? []).find((item) => item.id === v);
        return mapping ? `${mapping.code ?? ''} ${mapping.name ?? ''}` : v;
      },
    },
    { title: '常数', dataIndex: 'constantValue', key: 'constantValue', width: 110, render: (v: string | undefined) => v ?? '—' },
    { title: '符号', dataIndex: 'symbol', key: 'symbol', width: 70, render: (v: string | undefined) => v ?? '—' },
    { title: '拼接顺序', dataIndex: 'concatOrder', key: 'concatOrder', width: 90 },
    {
      title: '操作',
      key: 'actions',
      width: 120,
      render: (_, field) =>
        rule.status === 'DRAFT' && classRow?.status === 'DRAFT' ? (
          <RowActions>
            <RowAction tone="edit" onClick={() => setFieldModal({ rule, mode: 'edit', initial: field })}>
              编辑
            </RowAction>
            <RowAction
              tone="danger"
              onClick={() => {
                setActionError(null);
                setDeleteFieldFor({ rule, field });
              }}
            >
              删除
            </RowAction>
          </RowActions>
        ) : (
          <Typography.Text type="secondary">只读</Typography.Text>
        ),
    },
  ];

  const ruleColumns: TableProps<AccountingRuleRow>['columns'] = [
    { title: '规则编码', dataIndex: 'code', key: 'code', width: 150 },
    { title: '规则名称', dataIndex: 'name', key: 'name', width: 150 },
    { title: '分录顺序', dataIndex: 'displayOrder', key: 'displayOrder', width: 90 },
    { title: '状态', dataIndex: 'status', key: 'status', width: 90, render: (status: string | undefined) => <StatusTag status={status ?? ''} /> },
    { title: '有效期', key: 'period', width: 190, render: (_, row) => periodText(row) },
    {
      title: '操作',
      key: 'actions',
      width: 240,
      render: (_, rule) => (
        <RowActions>
          {rule.status === 'DRAFT' && classRow?.status === 'DRAFT' && (
            <RowAction tone="edit" onClick={() => setRuleModal({ mode: 'edit', initial: rule })}>
              编辑
            </RowAction>
          )}
          {rule.status === 'DRAFT' && (
            <RowAction tone="edit" onClick={() => ruleCopyMutation.mutate(rule)}>
              复制
            </RowAction>
          )}
          {rule.status === 'DRAFT' && (
            <RowAction
              tone="danger"
              onClick={() => {
                setActionError(null);
                ruleStatusMutation.mutate({ rule, disable: true });
              }}
            >
              停用
            </RowAction>
          )}
          {rule.status === 'DISABLED' && (
            <RowAction
              tone="edit"
              onClick={() => {
                setActionError(null);
                ruleStatusMutation.mutate({ rule, disable: false });
              }}
            >
              恢复
            </RowAction>
          )}
          {rule.status === 'DRAFT' && (
            <RowAction
              tone="danger"
              onClick={() => {
                setActionError(null);
                setDeleteRuleFor(rule);
              }}
            >
              删除
            </RowAction>
          )}
        </RowActions>
      ),
    },
  ];

  /** 规则展开行：取值行表格 + 添加入口 */
  const expandedRuleRow = (rule: AccountingRuleRow) => {
    const fields = editorState?.fieldRowsByRule[rule.id as number];
    return (
      <div data-testid={`rule-fields-${rule.id}`}>
        <Space style={{ marginBottom: 8 }}>
          <Button
            size="small"
            type="dashed"
            disabled={rule.status !== 'DRAFT' || classRow?.status !== 'DRAFT'}
            onClick={async () => {
              if (fields === undefined) await refreshRuleFields(rule.id as number);
              setFieldModal({ rule, mode: 'create' });
            }}
          >
            添加取值行
          </Button>
          <Typography.Text type="secondary">
            一行规则 = 一行分录；取值行拼接为该凭证表字段的取值（§4.3）
          </Typography.Text>
        </Space>
        <Table<AccountingRuleFieldRow>
          rowKey={(row) => row.id ?? row.voucherFieldCode ?? ''}
          size="small"
          columns={fieldColumnsOf(rule)}
          dataSource={fields ?? []}
          loading={fields === undefined}
          pagination={false}
          locale={{ emptyText: <Empty description="暂无取值行；必输凭证字段须有取值方可冻结（§5.3）" /> }}
        />
      </div>
    );
  };

  const mappingOptions = (mappingsQuery.data?.list ?? []).map((mapping) => ({
    value: mapping.id as number,
    label: `${mapping.code ?? ''} ${mapping.name ?? ''}`,
  }));
  const filterGroupOptions = (filterGroupsQuery.data?.list ?? []).map((group) => ({
    value: group.id as number,
    label: `${group.code ?? ''} ${group.name ?? ''}`,
  }));
  const voucherFieldOptions = (voucherFieldsQuery.data ?? []).map((field) => ({
    value: field.fieldCode ?? '',
    label: `${field.fieldCode ?? ''} ${field.fieldName ?? ''}（${field.fieldType ?? ''}${field.required ? '·必输' : ''}）`,
  }));
  const viewColumnOptions = (editorViewColumnsQuery.data ?? []).map((column) => ({
    value: column.columnName ?? '',
    label: `${column.columnName ?? ''}（${column.dataType ?? ''}）`,
  }));

  return (
    <PageShell
      title="会计分类与规则"
      description="场景筛选、明细分类、逐行分录取值；分类与规则随事件整体冻结，冻结前可用样本预览。"
      // 固定可视区（§8.4 增补）：页面占满视口剩余高度，表格体在面板内滚动
      fill
      // 主操作全页唯一置于页头右侧（§8.3）
      extra={
        <Button type="primary" ghost onClick={openCreate}>
          新建会计分类
        </Button>
      }
    >
      {messageContextHolder}
      {!createOpen && !editorState && actionError && (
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
      {validation && (
        <div style={{ marginBottom: 16 }}>
          <ErrorAlert
            message={`冻结前校验未通过 · ${validation.label}`}
            errorMessages={validation.errors}
            closable
            onClose={() => setValidation(null)}
          />
        </div>
      )}
      <Form
        layout="inline"
        onFinish={handleSearch}
        initialValues={{ code: codeLike, name: nameLike }}
        style={{ rowGap: 8, marginBottom: 16 }}
      >
        <Form.Item label="编码" name="code">
          <Input placeholder="模糊查询" allowClear style={{ width: 160 }} />
        </Form.Item>
        <Form.Item label="名称" name="name">
          <Input placeholder="模糊查询" allowClear style={{ width: 160 }} />
        </Form.Item>
        <Form.Item>
          <Space>
            <Button type="primary" htmlType="submit" loading={listQuery.isFetching}>
              查询
            </Button>
            <Button htmlType="button" onClick={handleReset} disabled={listQuery.isFetching}>
              重置
            </Button>
          </Space>
        </Form.Item>
      </Form>
      <Panel>
        <Table<AccountingClassRow>
          size="small"
          rowKey={(row) => row.id ?? row.code ?? ''}
          columns={tableColumns}
          dataSource={listRows}
          loading={listQuery.isFetching}
          scroll={
            // 固定可视区（§8.4 增补）：scroll.y 仅用于触发 rc-table 固定表头模式，
            // 表格体实际高度由 skin `.fmp4-page-shell--fill` 的 flex 链接管
            { x: 1470, y: 240 }
          }
          onChange={handleTableChange}
          locale={{
            // 空态两态（§8.6）：URL 存在任一筛选条件且结果空 → no-result；无条件且空 → no-data 引导新建
            emptyText: hasFilter ? (
              <ListEmptyState type="no-result" onReset={handleReset} />
            ) : (
              <ListEmptyState type="no-data" actionLabel="新建会计分类" onAction={openCreate} />
            ),
          }}
          pagination={false}
        />
        <ServerPagination page={page} pageSize={pageSize} total={listQuery.data?.total ?? 0} onChange={handlePageChange} />
      </Panel>

      <Modal
        title="新建会计分类"
        open={createOpen}
        onCancel={() => {
          setCreateOpen(false);
          setActionError(null);
        }}
        onOk={() => createForm.submit()}
        confirmLoading={createMutation.isPending}
        okText="创建"
        destroyOnHidden
      >
        {actionError && (
          <ErrorAlert
            code={actionError.code}
            message={actionError.message}
            details={actionError.details ?? undefined}
            traceId={actionError.traceId ?? undefined}
            closable
            onClose={() => setActionError(null)}
          />
        )}
        <Form<CreateFormValues>
          form={createForm}
          layout="vertical"
          onFinish={handleCreate}
          style={{ marginTop: 16 }}
        >
          <Form.Item
            label="编码"
            name="code"
            rules={[{ required: true, message: '请输入分类编码' }]}
            extra="全局唯一，创建后不可修改"
          >
            <Input placeholder="如 CLS-PAY-STANDARD" />
          </Form.Item>
          <Form.Item label="名称" name="name" rules={[{ required: true, message: '请输入分类名称' }]}>
            <Input placeholder="如 付款单标准场景" />
          </Form.Item>
          <Form.Item label="描述" name="description">
            <Input.TextArea rows={2} placeholder="选填" />
          </Form.Item>
          <Form.Item
            label="所属会计事件"
            name="accountingEventId"
            rules={[{ required: true, message: '请选择所属会计事件' }]}
            extra="绑定身份，创建后不可变；冲销事件不出现分类配置入口（后端拒绝）"
          >
            <Select
              showSearch
              optionFilterProp="label"
              placeholder="选择会计事件（正向事件）"
              loading={eventsQuery.isLoading}
              options={(eventsQuery.data?.list ?? [])
                .filter((event) => event.reverseBaseOriginal !== true)
                .map((event) => ({ value: event.id as number, label: `${event.code ?? ''} ${event.name ?? ''}` }))}
              onChange={() => createForm.setFieldValue('subEventId', undefined)}
            />
          </Form.Item>
          <Form.Item
            noStyle
            shouldUpdate={(prev, next) => prev.accountingEventId !== next.accountingEventId}
          >
            {({ getFieldValue }) => {
              const selectedEvent = (eventsQuery.data?.list ?? []).find(
                (item) => item.id === getFieldValue('accountingEventId'),
              );
              const subEvents = selectedEvent?.subEvents ?? [];
              return (
                <Form.Item
                  label="绑定子事件"
                  name="subEventId"
                  rules={[{ required: true, message: '请选择子事件' }]}
                  extra="绑定身份，保存后不可更改；同子事件的分类条件须确定唯一分类"
                >
                  <Select
                    showSearch
                    optionFilterProp="label"
                    placeholder={selectedEvent ? '选择子事件' : '先选择会计事件'}
                    disabled={!selectedEvent}
                    options={subEvents.map((sub) => ({ value: sub.id as number, label: sub.name ?? '' }))}
                    notFoundContent={selectedEvent ? <Empty image={Empty.PRESENTED_IMAGE_SIMPLE} description="该事件暂无子事件" /> : null}
                  />
                </Form.Item>
              );
            }}
          </Form.Item>
          <Form.Item
            label="绑定凭证表"
            name="voucherTemplateId"
            rules={[{ required: true, message: '请选择凭证表' }]}
            extra="绑定身份，保存后不可更改；分录取值按该表字段定义"
          >
            <Select
              showSearch
              optionFilterProp="label"
              placeholder="选择凭证表"
              loading={voucherTemplatesQuery.isLoading}
              options={(voucherTemplatesQuery.data?.list ?? []).map((template) => ({
                value: template.id as number,
                label: `${template.code ?? ''} ${template.name ?? ''}`,
              }))}
            />
          </Form.Item>
          <Form.Item
            label="场景筛选条件组（可选）"
            name="filterGroupId"
            extra="软引用条件组（在「条件组」页维护）；不选 = 无条件命中；同子事件多分类时须能确定唯一分类"
          >
            <Select
              showSearch
              optionFilterProp="label"
              allowClear
              options={filterGroupOptions}
              placeholder="选择条件组，或留空表示无条件命中"
              loading={filterGroupsQuery.isLoading}
            />
          </Form.Item>
          <Form.Item
            label="有效期"
            name="effectiveRange"
            rules={[
              { required: true, message: '请选择生效日期' },
              {
                validator: (_, value: [Dayjs | null, Dayjs | null] | undefined) => {
                  if (value?.[0] && value[1] && !value[0].isBefore(value[1])) {
                    return Promise.reject(new Error('生效日期须早于失效日期'));
                  }
                  return Promise.resolve();
                },
              },
            ]}
          >
            <DatePicker.RangePicker format="YYYY-MM-DD" allowEmpty={[false, true]} style={{ width: '100%' }} />
          </Form.Item>
        </Form>
      </Modal>

      <Drawer
        title={classRow ? `会计分类编辑 · ${classRow.code ?? ''}` : '会计分类编辑'}
        open={editorState !== null}
        onClose={() => {
          setEditorState(null);
          setActionError(null);
        }}
        width={960}
        destroyOnHidden
      >
        {classRow && (
          <Spin spinning={editorLoading || saveMutation.isPending}>
            <Descriptions
              size="small"
              column={3}
              bordered
              style={{ marginBottom: 16 }}
              items={[
                { key: 'code', label: '编码', children: classRow.code ?? '—' },
                { key: 'event', label: '所属事件', children: eventLabel(classRow.accountingEventId) },
                { key: 'status', label: '状态', children: <StatusTag status={classRow.status ?? ''} /> },
                { key: 'sub', label: '子事件', children: subEventLabel(classRow) },
                { key: 'voucher', label: '凭证表', children: voucherTemplateLabel(classRow.voucherTemplateId) },
                { key: 'period', label: '有效期', children: periodText(classRow) },
              ]}
            />
            <Typography.Paragraph type="secondary" style={{ marginBottom: 16 }}>
              分类无独立冻结状态：随所属会计事件整体冻结（事件级冻结产品抓手，§5.2）；分类自身可停用/恢复。
            </Typography.Paragraph>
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
            <Form<HeadFormValues> form={headForm} layout="vertical">
              <Form.Item label="名称" name="name" rules={[{ required: true, message: '请输入分类名称' }]}>
                <Input placeholder="如 付款单标准场景" />
              </Form.Item>
              <Form.Item label="描述" name="description">
                <Input.TextArea rows={2} placeholder="选填" />
              </Form.Item>
              <Form.Item
                label="场景筛选条件组（可选）"
                name="filterGroupId"
                extra="软引用条件组；不选 = 无条件命中；同子事件多分类时须能确定唯一分类（零命中/多命中执行时记失败）"
              >
                <Select
                  showSearch
                  optionFilterProp="label"
                  allowClear
                  options={filterGroupOptions}
                  placeholder="选择条件组，或留空表示无条件命中"
                  loading={filterGroupsQuery.isLoading}
                />
              </Form.Item>
              <Form.Item
                label="有效期"
                name="effectiveRange"
                rules={[
                  { required: true, message: '请选择生效日期' },
                  {
                    validator: (_, value: [Dayjs | null, Dayjs | null] | undefined) => {
                      if (value?.[0] && value[1] && !value[0].isBefore(value[1])) {
                        return Promise.reject(new Error('生效日期须早于失效日期'));
                      }
                      return Promise.resolve();
                    },
                  },
                ]}
              >
                <DatePicker.RangePicker format="YYYY-MM-DD" allowEmpty={[false, true]} style={{ width: '100%' }} />
              </Form.Item>
            </Form>

            <Panel
              title="分录规则（一行规则 = 一行分录）"
              padded
              extra={
                classRow.status === 'DRAFT' && (
                  <Button size="small" type="dashed" onClick={() => setRuleModal({ mode: 'create' })}>
                    添加分录规则
                  </Button>
                )
              }
            >
              <Table<AccountingRuleRow>
                rowKey={(row) => row.id ?? row.code ?? ''}
                size="small"
                columns={ruleColumns}
                dataSource={editorState?.rules ?? []}
                pagination={false}
                expandable={{
                  expandedRowRender: expandedRuleRow,
                  rowExpandable: () => true,
                  onExpand: (expanded, rule) => {
                    if (expanded && editorState?.fieldRowsByRule[rule.id as number] === undefined) {
                      void refreshRuleFields(rule.id as number);
                    }
                  },
                }}
                locale={{ emptyText: <Empty description="暂无分录规则；至少一组完整取值方可冻结（§5.3）" /> }}
              />
            </Panel>

            <Space style={{ marginTop: 16 }}>
              <Button type="primary" loading={saveMutation.isPending} onClick={handleSave}>
                保存
              </Button>
              <Button
                onClick={() => {
                  setEditorState(null);
                  setActionError(null);
                }}
              >
                取消
              </Button>
            </Space>
          </Spin>
        )}
      </Drawer>

      <ClassPreviewDrawer
        open={previewFor !== null}
        onClose={() => setPreviewFor(null)}
        classId={previewFor?.id}
        eventId={previewFor?.accountingEventId}
        configLabel={previewFor ? `${previewFor.code ?? ''} ${previewFor.name ?? ''}` : undefined}
      />

      <Modal
        title={ruleModal?.mode === 'create' ? '添加分录规则' : `编辑分录规则 · ${ruleModal?.initial?.code ?? ''}`}
        open={ruleModal !== null}
        onCancel={() => {
          if (!ruleSaveMutation.isPending) setRuleModal(null);
        }}
        onOk={async () => {
          try {
            const values = await ruleForm.validateFields();
            ruleSaveMutation.mutate(values);
          } catch {
            // 表单校验失败时 AntD 已在表单内展示错误
          }
        }}
        confirmLoading={ruleSaveMutation.isPending}
        okText="保存"
        destroyOnHidden
      >
        {actionError && (
          <ErrorAlert
            code={actionError.code}
            message={actionError.message}
            details={actionError.details ?? undefined}
            traceId={actionError.traceId ?? undefined}
            closable
            onClose={() => setActionError(null)}
          />
        )}
        <Form<RuleFormValues> form={ruleForm} layout="vertical" style={{ marginTop: 12 }}>
          <Form.Item
            label="规则编码"
            name="code"
            rules={[{ required: true, message: '请输入规则编码' }]}
            extra="分类内唯一"
          >
            <Input placeholder="如 RULE-STANDARD-01" />
          </Form.Item>
          <Form.Item label="规则名称" name="name" rules={[{ required: true, message: '请输入规则名称' }]}>
            <Input placeholder="如 标准分录-主表行" />
          </Form.Item>
          <Form.Item label="描述" name="description">
            <Input.TextArea rows={2} placeholder="选填" />
          </Form.Item>
          <Form.Item label="规则级筛选组（可选收窄）" name="filterGroupId">
            <Select showSearch optionFilterProp="label" allowClear options={filterGroupOptions} placeholder="选择条件组（可空）" />
          </Form.Item>
          <Form.Item label="分录顺序" name="displayOrder" extra="缺省 0">
            <InputNumber min={0} style={{ width: 160 }} />
          </Form.Item>
          <Form.Item
            label="有效期"
            name="effectiveRange"
            rules={[
              { required: true, message: '请选择生效日期' },
              {
                validator: (_, value: [Dayjs | null, Dayjs | null] | undefined) => {
                  if (value?.[0] && value[1] && !value[0].isBefore(value[1])) {
                    return Promise.reject(new Error('生效日期须早于失效日期'));
                  }
                  return Promise.resolve();
                },
              },
            ]}
          >
            <DatePicker.RangePicker format="YYYY-MM-DD" allowEmpty={[false, true]} style={{ width: '100%' }} />
          </Form.Item>
        </Form>
      </Modal>

      <Modal
        title={
          fieldModal
            ? fieldModal.mode === 'create'
              ? `添加取值行 · ${fieldModal.rule.code ?? ''}`
              : `编辑取值行 · ${fieldModal.initial?.voucherFieldCode ?? ''}`
            : '取值行'
        }
        open={fieldModal !== null}
        onCancel={() => {
          if (!fieldSaveMutation.isPending) setFieldModal(null);
        }}
        onOk={async () => {
          try {
            const values = await fieldForm.validateFields();
            fieldSaveMutation.mutate(values);
          } catch {
            // 表单校验失败时 AntD 已在表单内展示错误
          }
        }}
        confirmLoading={fieldSaveMutation.isPending}
        okText="保存"
        destroyOnHidden
      >
        {actionError && (
          <ErrorAlert
            code={actionError.code}
            message={actionError.message}
            details={actionError.details ?? undefined}
            traceId={actionError.traceId ?? undefined}
            closable
            onClose={() => setActionError(null)}
          />
        )}
        <Form<FieldFormValues> form={fieldForm} layout="vertical" style={{ marginTop: 12 }}>
          <Form.Item
            label="凭证表字段"
            name="voucherFieldCode"
            rules={[{ required: true, message: '请选择凭证表字段' }]}
            extra="从绑定凭证表的字段定义选择（不手输字段编码）"
          >
            <Select
              showSearch
              optionFilterProp="label"
              placeholder="选择凭证表字段"
              loading={voucherFieldsQuery.isLoading}
              options={voucherFieldOptions}
            />
          </Form.Item>
          <Form.Item label="取值方式" name="valueMethod" rules={[{ required: true }]}>
            <Radio.Group
              optionType="button"
              buttonStyle="solid"
              options={[
                { value: 'SOURCE_FIELD', label: '来源字段' },
                { value: 'MAPPING', label: '映射' },
                { value: 'CONSTANT', label: '常数' },
              ]}
            />
          </Form.Item>
          <Form.Item noStyle shouldUpdate={(prev, next) => prev.valueMethod !== next.valueMethod}>
            {({ getFieldValue }) => {
              const method = getFieldValue('valueMethod');
              if (method === 'SOURCE_FIELD') {
                return (
                  <Form.Item
                    label="来源视图列"
                    name="sourceField"
                    rules={[{ required: true, message: '请选择来源视图列' }]}
                    extra="从所属事件的来源逻辑视图列选择"
                  >
                    <Select
                      showSearch
                      optionFilterProp="label"
                      options={viewColumnOptions}
                      placeholder={sourceViewBase?.baseView ? '从来源视图列选择' : '来源视图解析中'}
                      disabled={!sourceViewBase?.baseView}
                      loading={editorViewColumnsQuery.isLoading}
                    />
                  </Form.Item>
                );
              }
              if (method === 'MAPPING') {
                return (
                  <Form.Item
                    label="映射定义"
                    name="mappingDefId"
                    rules={[{ required: true, message: '请选择映射定义' }]}
                    extra="复用「映射定义」页维护的映射（单字段/组合/值集）"
                  >
                    <Select
                      showSearch
                      optionFilterProp="label"
                      options={mappingOptions}
                      placeholder="选择映射定义"
                      loading={mappingsQuery.isLoading}
                    />
                  </Form.Item>
                );
              }
              if (method === 'CONSTANT') {
                return (
                  <Form.Item
                    label="常数值"
                    name="constantValue"
                    rules={[{ required: true, message: '请输入常数值' }]}
                  >
                    <Input placeholder="如 固定摘要文本" />
                  </Form.Item>
                );
              }
              return null;
            }}
          </Form.Item>
          <Form.Item label="符号" name="symbol" extra="金额/数值字段取反用 -1（红冲行取相反数）">
            <Select
              allowClear
              options={[
                { value: '+1', label: '+1（正向）' },
                { value: '-1', label: '-1（取反）' },
              ]}
              placeholder="缺省正向"
              style={{ width: 200 }}
            />
          </Form.Item>
          <Form.Item label="拼接顺序" name="concatOrder" extra="同字段多取值行按顺序拼接；缺省 0">
            <InputNumber min={0} style={{ width: 160 }} />
          </Form.Item>
        </Form>
      </Modal>

      <ConfirmDangerModal
        open={deleteFor !== null}
        title={deleteFor ? `确认删除会计分类「${deleteFor.code ?? ''} ${deleteFor.name ?? ''}」？` : ''}
        impact={
          <>
            <ul style={{ margin: 0, paddingLeft: 20 }}>
              <li>物理删除该分类及其分录规则与取值行，删除后不可恢复；</li>
              <li>仅 DRAFT 可删；已随事件冻结产生快照后，历史引用不受影响。</li>
            </ul>
            {actionError && (
              <ErrorAlert
                code={actionError.code}
                message={actionError.message}
                details={actionError.details ?? undefined}
                traceId={actionError.traceId ?? undefined}
                closable
                onClose={() => setActionError(null)}
              />
            )}
          </>
        }
        confirmText="确认删除"
        onCancel={() => {
          setDeleteFor(null);
          setActionError(null);
        }}
        onConfirm={() => {
          deleteMutation.mutate(deleteFor?.id as number);
          setDeleteFor(null);
        }}
      />

      <ConfirmDangerModal
        open={statusFor !== null}
        title={
          statusFor
            ? statusFor.disable
              ? `确认停用会计分类「${statusFor.row.code ?? ''} ${statusFor.row.name ?? ''}」？`
              : `确认恢复会计分类「${statusFor.row.code ?? ''} ${statusFor.row.name ?? ''}」？`
            : ''
        }
        impact={
          <>
            <ul style={{ margin: 0, paddingLeft: 20 }}>
              <li>
                {statusFor?.disable
                  ? '停用后不再被新执行批选择，历史批次与凭证不受影响；'
                  : '恢复后重新参与新执行批的分类匹配；'}
              </li>
              <li>分类随事件整体冻结（无独立冻结状态）；</li>
            </ul>
            {actionError && (
              <ErrorAlert
                code={actionError.code}
                message={actionError.message}
                details={actionError.details ?? undefined}
                traceId={actionError.traceId ?? undefined}
                closable
                onClose={() => setActionError(null)}
              />
            )}
          </>
        }
        confirmText={statusFor?.disable ? '确认停用' : '确认恢复'}
        onCancel={() => {
          setStatusFor(null);
          setActionError(null);
        }}
        onConfirm={() => {
          statusMutation.mutate({ id: statusFor?.row.id as number, disable: statusFor?.disable ?? true });
          setStatusFor(null);
        }}
      />

      <ConfirmDangerModal
        open={deleteRuleFor !== null}
        title={deleteRuleFor ? `确认删除分录规则「${deleteRuleFor.code ?? ''} ${deleteRuleFor.name ?? ''}」？` : ''}
        impact={
          <>
            <ul style={{ margin: 0, paddingLeft: 20 }}>
              <li>物理删除该规则及其全部取值行，删除后不可恢复；</li>
              <li>删除后该分录行不再生成（须保证剩余规则仍能组成完整凭证）。</li>
            </ul>
            {actionError && (
              <ErrorAlert
                code={actionError.code}
                message={actionError.message}
                details={actionError.details ?? undefined}
                traceId={actionError.traceId ?? undefined}
                closable
                onClose={() => setActionError(null)}
              />
            )}
          </>
        }
        confirmText="确认删除"
        onCancel={() => {
          setDeleteRuleFor(null);
          setActionError(null);
        }}
        onConfirm={() => {
          ruleDeleteMutation.mutate(deleteRuleFor as AccountingRuleRow);
        }}
      />

      <ConfirmDangerModal
        open={deleteFieldFor !== null}
        title={
          deleteFieldFor
            ? `确认删除「${deleteFieldFor.rule.code ?? ''}」的取值行（${deleteFieldFor.field.voucherFieldCode ?? ''}）？`
            : ''
        }
        impact={
          <>
            <ul style={{ margin: 0, paddingLeft: 20 }}>
              <li>物理删除该取值行，删除后不可恢复；</li>
              <li>必输凭证字段缺取值时冻结校验将拦截（§5.3）。</li>
            </ul>
            {actionError && (
              <ErrorAlert
                code={actionError.code}
                message={actionError.message}
                details={actionError.details ?? undefined}
                traceId={actionError.traceId ?? undefined}
                closable
                onClose={() => setActionError(null)}
              />
            )}
          </>
        }
        confirmText="确认删除"
        onCancel={() => {
          setDeleteFieldFor(null);
          setActionError(null);
        }}
        onConfirm={() => {
          fieldDeleteMutation.mutate(deleteFieldFor as { rule: AccountingRuleRow; field: AccountingRuleFieldRow });
        }}
      />
    </PageShell>
  );
}

export default AccountingClassListPage;
