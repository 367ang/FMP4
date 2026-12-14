import { useMutation, useQuery, useQueryClient, keepPreviousData } from '@tanstack/react-query';
import {
  Button,
  DatePicker,
  Descriptions,
  Drawer,
  Empty,
  Form,
  Input,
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
import ReleaseHistoryDrawer from '../components/ReleaseHistoryDrawer';
import SubEventEditModal from '../components/SubEventEditModal';

type AccountingEventRow = components['schemas']['AccountingEventResponse'];
type AccountingEventPage = components['schemas']['PageResponseAccountingEventResponse'];
type SubEventRow = components['schemas']['SubEventResponse'];
type ViewColumnRow = components['schemas']['ViewColumn'];

/**
 * 会计事件配置页（P4·02FE，概要设计 §4.1「会计引擎·会计事件」、§4.3 配置器、§5.3 冻结前完整性校验）。
 *
 * 事件与来源一对一（eventSourceId 绑定身份，创建后不可变）；入账字段（日期/状态/账务信息/单据编码）
 * 与子事件字段一律从来源视图列元数据（GET /accounting-events/view-columns）下拉选择，不手输列名。
 * 冲销事件（reverseBaseOriginal=true）配置三属性（基于原单冲销/正向事件引用/关联键映射），
 * 不配置分类/分录规则（凭证由统一冲销服务复制原凭证取反生成，§6.5；03FE 入口对冲销事件隐藏）。
 * 冻结为事件级整体固化（含子事件与冲销三属性），解冻原地回 DRAFT，历史快照可查（§5.2）。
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

function pageAccountingEvents(params: {
  code?: string;
  name?: string;
  page?: number;
  pageSize?: number;
  sortField?: AccountingEventSortField;
  sortOrder?: 'asc' | 'desc';
}): Promise<AccountingEventPage> {
  return httpClient.get<AccountingEventPage>('/api/v1/accounting-events', { query: params });
}

function createAccountingEvent(payload: components['schemas']['AccountingEventCreateRequest']): Promise<AccountingEventRow> {
  return httpClient.post<AccountingEventRow>('/api/v1/accounting-events', { body: payload });
}

function updateAccountingEvent(id: number, payload: components['schemas']['AccountingEventUpdateRequest']): Promise<AccountingEventRow> {
  return httpClient.put<AccountingEventRow>(`/api/v1/accounting-events/${id}`, { body: payload });
}

function deleteAccountingEvent(id: number): Promise<undefined> {
  return httpClient.delete<undefined>(`/api/v1/accounting-events/${id}`);
}

function fetchEventDetail(id: number): Promise<AccountingEventRow> {
  return httpClient.get<AccountingEventRow>(`/api/v1/accounting-events/${id}`);
}

function fetchEventSources(): Promise<components['schemas']['PageResponseEventSourceResponse']> {
  return httpClient.get<components['schemas']['PageResponseEventSourceResponse']>('/api/v1/event-sources', {
    query: { page: 1, pageSize: 200 },
  });
}

/** 来源逻辑视图列元数据（字段选择走元数据，不手输列名） */
function fetchViewColumns(baseView: string): Promise<ViewColumnRow[]> {
  return httpClient.get<ViewColumnRow[]>('/api/v1/accounting-events/view-columns', { query: { baseView } });
}

function validateAccountingEvent(id: number): Promise<components['schemas']['AccountingEventValidationResponse']> {
  return httpClient.post<components['schemas']['AccountingEventValidationResponse']>(`/api/v1/accounting-events/${id}/validate`);
}

function freezeAccountingEvent(id: number): Promise<components['schemas']['ReleaseResponse']> {
  return httpClient.post<components['schemas']['ReleaseResponse']>(`/api/v1/accounting-events/${id}/freeze`, {
    body: {} satisfies components['schemas']['AccountingEventActionRequest'],
  });
}

function unfreezeAccountingEvent(id: number): Promise<undefined> {
  return httpClient.post<undefined>(`/api/v1/accounting-events/${id}/unfreeze`, {
    body: {} satisfies components['schemas']['AccountingEventActionRequest'],
  });
}

function deleteSubEvent(eventId: number, subEventId: number): Promise<undefined> {
  return httpClient.delete<undefined>(`/api/v1/accounting-events/${eventId}/sub-events/${subEventId}`);
}

/** 正向事件候选（forwardEventId 下拉；全量后前端筛 FROZEN） */
function fetchForwardCandidates(): Promise<AccountingEventPage> {
  return httpClient.get<AccountingEventPage>('/api/v1/accounting-events', { query: { page: 1, pageSize: 200 } });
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

/** 列操作按状态渲染：DRAFT 可编辑/校验/冻结/删除，FROZEN 仅解冻，版本历史全状态可用 */
function actionsForRow(
  row: AccountingEventRow,
  handlers: {
    onEdit: () => void;
    onValidate: () => void;
    onFreeze: () => void;
    onUnfreeze: () => void;
    onHistory: () => void;
    onDelete: () => void;
  },
) {
  return (
    <RowActions>
      {row.status === 'DRAFT' && (
        <RowAction tone="edit" onClick={handlers.onEdit}>
          编辑
        </RowAction>
      )}
      {row.status === 'DRAFT' && (
        <RowAction onClick={handlers.onValidate}>
          校验
        </RowAction>
      )}
      {row.status === 'DRAFT' && (
        <RowAction tone="danger" onClick={handlers.onFreeze}>
          冻结
        </RowAction>
      )}
      {row.status === 'FROZEN' && (
        <RowAction tone="danger" onClick={handlers.onUnfreeze}>
          解冻
        </RowAction>
      )}
      <RowAction onClick={handlers.onHistory}>
        版本历史
      </RowAction>
      {row.status === 'DRAFT' && (
        <RowAction tone="danger" onClick={handlers.onDelete}>
          删除
        </RowAction>
      )}
    </RowActions>
  );
}

interface CreateFormValues {
  code: string;
  name: string;
  description?: string;
  eventSourceId?: number;
  accountingDateField?: string;
  accountingStatusField?: string;
  remarkField?: string;
  bizNoField?: string;
  effectiveRange?: [Dayjs | null, Dayjs | null] | null;
}

interface HeadFormValues {
  name: string;
  description?: string;
  accountingDateField?: string;
  accountingStatusField?: string;
  remarkField?: string;
  bizNoField?: string;
  reverseBaseOriginal: boolean;
  forwardEventId?: number;
  reverseKeyBField?: string;
  reverseKeyAField?: string;
  effectiveRange?: [Dayjs | null, Dayjs | null] | null;
}

/** 入账信息字段四件套（来源视图列，元数据下拉） */
const ENTRY_FIELD_ITEMS: { name: keyof CreateFormValues & keyof HeadFormValues; label: string; hint: string }[] = [
  { name: 'accountingDateField', label: '入账日期字段', hint: '入账日期取自该列（批次显式传入会计日期）' },
  { name: 'accountingStatusField', label: '入账状态字段', hint: '状态回写列（NEW/GENERATED/…）' },
  { name: 'remarkField', label: '账务信息字段', hint: '记录级 remark 回写列' },
  { name: 'bizNoField', label: '单据编码字段', hint: '业务单据编码列' },
];

/** antd Table 排序方向（rc-table SortOrder 的表头激活子集） */
type AntdSortOrder = 'ascend' | 'descend';

/** 排序白名单（契约 GET /api/v1/accounting-events，ADR-0010）：页面仅发送白名单键；rowVersion/updatedAt 无对应列，仅兜底脏 URL */
type AccountingEventSortField = 'code' | 'name' | 'status' | 'rowVersion' | 'updatedAt';

const ACCOUNTING_EVENT_SORT_FIELDS = new Set<string>(['code', 'name', 'status', 'rowVersion', 'updatedAt']);

/** 列设置元数据（《规范》§8.4）：主标识列（编码）与操作列不可隐藏；须与下方 columns 的列集合保持同步 */
const ACCOUNTING_EVENT_COLUMN_META = [
  { key: 'code', title: '编码', alwaysVisible: true },
  { key: 'name', title: '名称' },
  { key: 'eventSourceId', title: '事件来源' },
  { key: 'reverseBaseOriginal', title: '类型' },
  { key: 'accountingDateField', title: '入账日期字段' },
  { key: 'status', title: '状态' },
  { key: 'period', title: '有效期' },
  { key: 'actions', title: '操作', alwaysVisible: true },
] as const;

function AccountingEventListPage() {
  const [searchParams, setSearchParams] = useSearchParams();
  const codeLike = searchParams.get('code') ?? '';
  const nameLike = searchParams.get('name') ?? '';
  const { page, pageSize } = parsePagination(searchParams);
  // 排序状态进 URL（§8.3 / ADR-0010）：非法值视为未排序（页面只发白名单键，此处兜底脏 URL）
  const sortFieldParam = searchParams.get('sortField');
  const sortField =
    sortFieldParam && ACCOUNTING_EVENT_SORT_FIELDS.has(sortFieldParam)
      ? (sortFieldParam as AccountingEventSortField)
      : undefined;
  const sortOrderParam = searchParams.get('sortOrder');
  const sortOrder = sortOrderParam === 'asc' || sortOrderParam === 'desc' ? sortOrderParam : undefined;
  // 列设置偏好（§8.4）：localStorage 键 fmp4-cols.accounting-events，脏数据/超集安全回退全显
  const { hiddenKeys, toggleColumn, resetToDefault } = useColumnSettings(
    'accounting-events',
    ACCOUNTING_EVENT_COLUMN_META,
  );

  const [createOpen, setCreateOpen] = useState(false);
  const [editorState, setEditorState] = useState<AccountingEventRow | null>(null);
  const [editorLoading, setEditorLoading] = useState(false);
  const [historyFor, setHistoryFor] = useState<AccountingEventRow | null>(null);
  const [freezeFor, setFreezeFor] = useState<AccountingEventRow | null>(null);
  const [unfreezeFor, setUnfreezeFor] = useState<AccountingEventRow | null>(null);
  const [deleteFor, setDeleteFor] = useState<AccountingEventRow | null>(null);
  const [subEventModal, setSubEventModal] = useState<{ mode: 'create' | 'edit'; initial?: SubEventRow } | null>(null);
  const [deleteSubFor, setDeleteSubFor] = useState<SubEventRow | null>(null);
  const [validation, setValidation] = useState<{ label: string; errors: string[] } | null>(null);
  const [actionError, setActionError] = useState<ApiError | null>(null);
  const [createForm] = Form.useForm<CreateFormValues>();
  const [headForm] = Form.useForm<HeadFormValues>();
  const queryClient = useQueryClient();
  const [messageApi, messageContextHolder] = message.useMessage();

  const listQuery = useQuery({
    queryKey: ['accountingEvents', codeLike, nameLike, page, pageSize, sortField, sortOrder],
    queryFn: () =>
      pageAccountingEvents({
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

  // 事件来源选项与 id→baseView 映射（新建选择、编辑解析视图列）
  const eventSourcesQuery = useQuery({
    queryKey: ['eventSources', 'all-options'],
    queryFn: fetchEventSources,
    staleTime: 5 * 60_000,
  });

  /** 事件 ID → 所属来源逻辑视图 */
  const resolveBaseView = (eventSourceId?: number): string | undefined =>
    (eventSourcesQuery.data?.list ?? []).find((source) => source.id === eventSourceId)?.baseView;

  // 新建 Modal：已选来源的视图列元数据（监听来源选择联动加载视图列）
  const createSourceId = Form.useWatch('eventSourceId', createForm);
  const createBaseView = resolveBaseView(createSourceId);
  const createViewColumnsQuery = useQuery({
    queryKey: ['accountingEventViewColumns', createBaseView, 'create'],
    queryFn: () => fetchViewColumns(createBaseView as string),
    enabled: createOpen && !!createBaseView,
  });

  // 编辑抽屉：本事件来源视图列元数据
  const sourceBaseView = editorState ? resolveBaseView(editorState.eventSourceId) : undefined;
  const viewColumnsQuery = useQuery({
    queryKey: ['accountingEventViewColumns', sourceBaseView, 'edit'],
    queryFn: () => fetchViewColumns(sourceBaseView as string),
    enabled: editorState !== null && !!sourceBaseView,
  });

  // 冲销事件：正向事件候选（仅已冻结的正向事件可选）
  const editorIsReverse = editorState?.reverseBaseOriginal === true;
  const forwardCandidatesQuery = useQuery({
    queryKey: ['accountingEvents', 'forward-candidates'],
    queryFn: fetchForwardCandidates,
    enabled: editorIsReverse,
  });
  const forwardCandidates = (forwardCandidatesQuery.data?.list ?? []).filter(
    (row) => row.status === 'FROZEN' && row.id !== editorState?.id,
  );

  // 冲销事件：正向事件详情（A 侧字段下拉需要其来源视图列）
  const forwardEventId = editorState?.forwardEventId ?? undefined;
  const forwardDetailQuery = useQuery({
    queryKey: ['accountingEventDetail', forwardEventId],
    queryFn: () => fetchEventDetail(forwardEventId as number),
    enabled: editorIsReverse && forwardEventId != null,
  });
  const forwardBaseView = resolveBaseView(forwardDetailQuery.data?.eventSourceId);
  const forwardViewColumnsQuery = useQuery({
    queryKey: ['accountingEventViewColumns', forwardBaseView, 'forward'],
    queryFn: () => fetchViewColumns(forwardBaseView as string),
    enabled: !!forwardBaseView,
  });

  const createMutation = useMutation({
    mutationFn: createAccountingEvent,
    onSuccess: (created) => {
      messageApi.success('会计事件已创建，请继续配置入账字段与子事件', 2);
      setCreateOpen(false);
      setActionError(null);
      createForm.resetFields();
      queryClient.invalidateQueries({ queryKey: ['accountingEvents'] });
      openEditor(created);
    },
    onError: (error: Error) => setActionError(toApiError(error)),
  });

  const saveMutation = useMutation({
    mutationFn: saveEditor,
    onSuccess: () => {
      messageApi.success('会计事件已保存', 1);
      setEditorState(null);
      setActionError(null);
      queryClient.invalidateQueries({ queryKey: ['accountingEvents'] });
    },
    onError: (error: Error) => setActionError(toApiError(error)),
  });

  const deleteMutation = useMutation({
    mutationFn: deleteAccountingEvent,
    onSuccess: () => {
      messageApi.success('会计事件已删除', 1);
      setActionError(null);
      queryClient.invalidateQueries({ queryKey: ['accountingEvents'] });
    },
    onError: (error: Error) => setActionError(toApiError(error)),
  });

  const validateMutation = useMutation({
    mutationFn: (row: AccountingEventRow) => validateAccountingEvent(row.id as number),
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

  const freezeMutation = useMutation({
    mutationFn: (row: AccountingEventRow) => freezeAccountingEvent(row.id as number),
    onSuccess: (release) => {
      messageApi.success(`冻结成功，快照 v${release.versionNo ?? '—'} 已写入 rule_release`, 3);
      setFreezeFor(null);
      setActionError(null);
      queryClient.invalidateQueries({ queryKey: ['accountingEvents'] });
    },
    onError: (error: Error) => setActionError(toApiError(error)),
  });

  const unfreezeMutation = useMutation({
    mutationFn: (row: AccountingEventRow) => unfreezeAccountingEvent(row.id as number),
    onSuccess: () => {
      messageApi.success('解冻成功，已回到可编辑草稿（冻结快照保留可查）', 3);
      setUnfreezeFor(null);
      setActionError(null);
      queryClient.invalidateQueries({ queryKey: ['accountingEvents'] });
    },
    onError: (error: Error) => setActionError(toApiError(error)),
  });

  const deleteSubMutation = useMutation({
    mutationFn: (row: SubEventRow) => deleteSubEvent(editorState?.id as number, row.id as number),
    onSuccess: async () => {
      messageApi.success('子事件已删除', 1);
      setDeleteSubFor(null);
      if (editorState?.id != null) await refreshEditorDetail(editorState.id);
    },
    onError: (error: Error) => setActionError(toApiError(error)),
  });

  /** 编辑保存：携带 rowVersion 乐观锁；冲销关闭时清理三属性 */
  async function saveEditor(head: HeadFormValues): Promise<void> {
    const row = editorState;
    if (!row) return;
    const effectiveFrom = head.effectiveRange?.[0]?.format('YYYY-MM-DD');
    if (!effectiveFrom) throw new Error('请选择生效日期');
    await updateAccountingEvent(row.id as number, {
      name: head.name,
      description: head.description,
      accountingDateField: head.accountingDateField as string,
      accountingStatusField: head.accountingStatusField as string,
      remarkField: head.remarkField as string,
      bizNoField: head.bizNoField as string,
      reverseBaseOriginal: head.reverseBaseOriginal,
      forwardEventId: head.reverseBaseOriginal ? head.forwardEventId : undefined,
      reverseKeyBField: head.reverseBaseOriginal ? head.reverseKeyBField : undefined,
      reverseKeyAField: head.reverseBaseOriginal ? head.reverseKeyAField : undefined,
      effectiveFrom,
      effectiveTo: head.effectiveRange?.[1]?.format('YYYY-MM-DD') ?? undefined,
      rowVersion: row.rowVersion ?? 0,
    });
  }

  async function openEditor(row: AccountingEventRow) {
    setActionError(null);
    setEditorLoading(true);
    try {
      const detail = await fetchEventDetail(row.id as number);
      setEditorState(detail);
    } catch (error) {
      setActionError(toApiError(error as Error));
    } finally {
      setEditorLoading(false);
    }
  }

  /** 子事件增删改后刷新事件详情（子事件随事件整体冻结） */
  async function refreshEditorDetail(id: number) {
    try {
      const detail = await fetchEventDetail(id);
      setEditorState(detail);
    } catch (error) {
      setActionError(toApiError(error as Error));
    }
    queryClient.invalidateQueries({ queryKey: ['accountingEvents'] });
  }

  // 编辑抽屉打开后回填表单（Drawer 内容随 open 挂载，须在挂载后回填）
  useEffect(() => {
    if (editorState) {
      headForm.setFieldsValue({
        name: editorState.name,
        description: editorState.description ?? undefined,
        accountingDateField: editorState.accountingDateField,
        accountingStatusField: editorState.accountingStatusField,
        remarkField: editorState.remarkField,
        bizNoField: editorState.bizNoField,
        reverseBaseOriginal: editorState.reverseBaseOriginal ?? false,
        forwardEventId: editorState.forwardEventId ?? undefined,
        reverseKeyBField: editorState.reverseKeyBField ?? undefined,
        reverseKeyAField: editorState.reverseKeyAField ?? undefined,
        effectiveRange: toRange(editorState),
      });
    }
  }, [editorState, headForm]);

  const openCreate = () => {
    setActionError(null);
    setCreateOpen(true);
  };

  /** 白名单列的排序三态配置（§8.4 / ADR-0010）：受控 sortOrder 由 URL 反推，刷新后排序态完整恢复 */
  const sortProps = (field: AccountingEventSortField) => ({
    sorter: true as const,
    sortDirections: ['ascend', 'descend'] as AntdSortOrder[],
    sortOrder: (sortField === field ? (sortOrder === 'desc' ? 'descend' : 'ascend') : null) as AntdSortOrder | null,
  });

  const handleTableChange: TableProps<AccountingEventRow>['onChange'] = (pagination, filters, sorter) => {
    // 排序三态写入 URL（§8.4 / ADR-0010）：ascend→asc、descend→desc、取消→清两参；排序变更页码归 1（§8.7）
    void pagination;
    void filters;
    const next = new URLSearchParams(searchParams);
    const active = Array.isArray(sorter) ? sorter[0] : sorter;
    const field =
      typeof active?.field === 'string' && ACCOUNTING_EVENT_SORT_FIELDS.has(active.field) ? active.field : undefined;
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
      eventSourceId: values.eventSourceId as number,
      accountingDateField: values.accountingDateField as string,
      accountingStatusField: values.accountingStatusField as string,
      remarkField: values.remarkField as string,
      bizNoField: values.bizNoField as string,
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

  const columns: TableProps<AccountingEventRow>['columns'] = [
    {
      title: '编码',
      dataIndex: 'code',
      key: 'code',
      width: 180,
      ...sortProps('code'),
      // 编码类一键复制（§8.4）
      render: (value: string | undefined) => <Typography.Text copyable>{value}</Typography.Text>,
    },
    { title: '名称', dataIndex: 'name', key: 'name', width: 170, ...sortProps('name') },
    {
      title: '事件来源',
      dataIndex: 'eventSourceId',
      key: 'eventSourceId',
      width: 200,
      render: (value: number | undefined) => {
        const source = (eventSourcesQuery.data?.list ?? []).find((item) => item.id === value);
        return source ? `${source.code ?? ''} ${source.name ?? ''}` : value ?? '—';
      },
    },
    {
      title: '类型',
      dataIndex: 'reverseBaseOriginal',
      key: 'reverseBaseOriginal',
      width: 100,
      render: (value: boolean | undefined) =>
        value === true ? (
          <Typography.Text>冲销事件</Typography.Text>
        ) : (
          <Typography.Text type="secondary">正向</Typography.Text>
        ),
    },
    { title: '入账日期字段', dataIndex: 'accountingDateField', key: 'accountingDateField', width: 140 },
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
    { title: '有效期', key: 'period', width: 210, render: (_, row) => periodText(row) },
    {
      // 列设置齿轮置于操作列表头内居右（§8.4，2026-12-13 用户验收修订）：偏好持久化 fmp4-cols.accounting-events
      title: (
        <span className="fmp4-col-head-actions">
          操作
          <TableColumnSettings
            options={ACCOUNTING_EVENT_COLUMN_META}
            hiddenKeys={hiddenKeys}
            onToggle={toggleColumn}
            onResetToDefault={resetToDefault}
          />
        </span>
      ),
      key: 'actions',
      /* 操作列固定宽度防换行（§8.4 增补）：按 4 个行按钮估宽 */
      width: 260,
      // 操作列固定右侧（§8.4），配合 scroll.x
      fixed: 'right',
      render: (_, row) =>
        actionsForRow(row, {
          onEdit: () => openEditor(row),
          onValidate: () => validateMutation.mutate(row),
          onFreeze: () => {
            setActionError(null);
            setFreezeFor(row);
          },
          onUnfreeze: () => {
            setActionError(null);
            setUnfreezeFor(row);
          },
          onHistory: () => setHistoryFor(row),
          onDelete: () => {
            setActionError(null);
            setDeleteFor(row);
          },
        }),
    },
  ];

  // 列设置过滤（§8.4）：以 hiddenKeys 过滤传入 Table 的 columns
  const tableColumns = columns.filter((c) => !hiddenKeys.has(String(c.key)));

  /** 视图列下拉选项（columnName 小写 + dataType） */
  const toColumnOptions = (columnsMeta: ViewColumnRow[] | undefined) =>
    (columnsMeta ?? []).map((column) => ({
      value: column.columnName ?? '',
      label: `${column.columnName ?? ''}（${column.dataType ?? ''}）`,
    }));

  const sourceColumnOptions = toColumnOptions(viewColumnsQuery.data);
  const createColumnOptions = toColumnOptions(createViewColumnsQuery.data);
  const forwardColumnOptions = toColumnOptions(forwardViewColumnsQuery.data);

  /** 子事件表格（编辑抽屉内行编辑；冻结只读） */
  const subColumns: TableProps<SubEventRow>['columns'] = [
    { title: '名称', dataIndex: 'name', key: 'name', width: 180 },
    { title: '主键字段', dataIndex: 'primaryKeyField', key: 'primaryKeyField', width: 150 },
    { title: '单据号字段', dataIndex: 'bizNoField', key: 'bizNoField', width: 140 },
    { title: '日期字段', dataIndex: 'dateField', key: 'dateField', width: 130 },
    { title: '顺序', dataIndex: 'displayOrder', key: 'displayOrder', width: 70 },
    {
      title: '操作',
      key: 'actions',
      width: 120,
      render: (_, row) =>
        editorState?.status === 'DRAFT' ? (
          <RowActions>
            <RowAction tone="edit" onClick={() => setSubEventModal({ mode: 'edit', initial: row })}>
              编辑
            </RowAction>
            <RowAction
              tone="danger"
              onClick={() => {
                setActionError(null);
                setDeleteSubFor(row);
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

  return (
    <PageShell
      title="会计事件配置"
      description="子事件、入账字段、状态/日期/单据字段；事件与来源一对一，冻结后只读，解冻创建新草稿。"
      // 固定可视区（§8.4 增补）：页面占满视口剩余高度，表格体在面板内滚动
      fill
      // 主操作全页唯一置于页头右侧（§8.3）
      extra={
        <Button type="primary" ghost onClick={openCreate}>
          新建会计事件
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
        <Table<AccountingEventRow>
          size="small"
          rowKey={(row) => row.id ?? row.code ?? ''}
          columns={tableColumns}
          dataSource={listRows}
          loading={listQuery.isFetching}
          scroll={
            // 固定可视区（§8.4 增补）：scroll.y 仅用于触发 rc-table 固定表头模式，
            // 表格体实际高度由 skin `.fmp4-page-shell--fill` 的 flex 链接管
            { x: 1350, y: 240 }
          }
          onChange={handleTableChange}
          locale={{
            // 空态两态（§8.6）：URL 存在任一筛选条件且结果空 → no-result；无条件且空 → no-data 引导新建
            emptyText: hasFilter ? (
              <ListEmptyState type="no-result" onReset={handleReset} />
            ) : (
              <ListEmptyState type="no-data" actionLabel="新建会计事件" onAction={openCreate} />
            ),
          }}
          pagination={false}
        />
        <ServerPagination page={page} pageSize={pageSize} total={listQuery.data?.total ?? 0} onChange={handlePageChange} />
      </Panel>

      <Modal
        title="新建会计事件"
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
            rules={[{ required: true, message: '请输入会计事件编码' }]}
            extra="全局唯一，创建后不可修改"
          >
            <Input placeholder="如 EV-PAY-ORDER" />
          </Form.Item>
          <Form.Item label="名称" name="name" rules={[{ required: true, message: '请输入会计事件名称' }]}>
            <Input placeholder="如 付款单成交入账" />
          </Form.Item>
          <Form.Item label="描述" name="description">
            <Input.TextArea rows={2} placeholder="选填" />
          </Form.Item>
          <Form.Item
            label="事件来源"
            name="eventSourceId"
            rules={[{ required: true, message: '请选择事件来源' }]}
            extra="事件与来源一对一（绑定身份，创建后不可变）；冲销属性在编辑中配置"
          >
            <Select
              showSearch
              optionFilterProp="label"
              placeholder="选择事件来源"
              loading={eventSourcesQuery.isLoading}
              options={(eventSourcesQuery.data?.list ?? []).map((source) => ({
                value: source.id as number,
                label: `${source.code ?? ''} ${source.name ?? ''}`,
              }))}
              onChange={() => {
                createForm.setFieldsValue({
                  accountingDateField: undefined,
                  accountingStatusField: undefined,
                  remarkField: undefined,
                  bizNoField: undefined,
                });
              }}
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
          {ENTRY_FIELD_ITEMS.map((item) => (
            <Form.Item
              key={item.name}
              label={item.label}
              name={item.name}
              rules={[{ required: true, message: `请选择${item.label}` }]}
              extra={item.hint}
            >
              <Select
                showSearch
                optionFilterProp="label"
                placeholder={createBaseView ? '从来源视图列选择' : '先选择事件来源'}
                disabled={!createBaseView}
                loading={createViewColumnsQuery.isLoading}
                options={createColumnOptions}
              />
            </Form.Item>
          ))}
        </Form>
      </Modal>

      <Drawer
        title={editorState ? `会计事件编辑 · ${editorState.code ?? ''}` : '会计事件编辑'}
        open={editorState !== null}
        onClose={() => {
          setEditorState(null);
          setActionError(null);
        }}
        width={920}
        destroyOnHidden
      >
        {editorState && (
          <Spin spinning={editorLoading || saveMutation.isPending}>
            <Descriptions
              size="small"
              column={3}
              bordered
              style={{ marginBottom: 16 }}
              items={[
                { key: 'code', label: '编码', children: editorState.code ?? '—' },
                {
                  key: 'source',
                  label: '事件来源',
                  children: (() => {
                    const source = (eventSourcesQuery.data?.list ?? []).find(
                      (item) => item.id === editorState.eventSourceId,
                    );
                    return source ? `${source.code ?? ''} ${source.name ?? ''}` : editorState.eventSourceId ?? '—';
                  })(),
                },
                { key: 'status', label: '状态', children: <StatusTag status={editorState.status ?? ''} /> },
                {
                  key: 'kind',
                  label: '事件类型',
                  children: editorState.reverseBaseOriginal === true ? '冲销事件' : '正向事件',
                },
                { key: 'view', label: '来源视图', children: sourceBaseView ?? '—' },
                { key: 'period', label: '有效期', children: periodText(editorState) },
              ]}
            />
            {editorState.reverseBaseOriginal === true && (
              <Typography.Paragraph type="warning" style={{ marginBottom: 16 }}>
                冲销事件不配置分类/分录规则：凭证由统一冲销服务按关联键定位原凭证复制取反生成（概要设计 §6.5）。
              </Typography.Paragraph>
            )}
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
              <Form.Item label="名称" name="name" rules={[{ required: true, message: '请输入会计事件名称' }]}>
                <Input placeholder="如 付款单成交入账" />
              </Form.Item>
              <Form.Item label="描述" name="description">
                <Input.TextArea rows={2} placeholder="选填" />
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
              <Form.Item
                label="基于原单冲销"
                name="reverseBaseOriginal"
                extra="是 = 冲销事件（不配置分类/分录规则，须配正向事件引用与关联键映射）"
              >
                <Radio.Group
                  optionType="button"
                  buttonStyle="solid"
                  options={[
                    { value: false, label: '否（正向事件）' },
                    { value: true, label: '是（冲销事件）' },
                  ]}
                />
              </Form.Item>
              {ENTRY_FIELD_ITEMS.map((item) => (
                <Form.Item
                  key={item.name}
                  label={item.label}
                  name={item.name}
                  rules={[{ required: true, message: `请选择${item.label}` }]}
                  extra={item.hint}
                >
                  <Select
                    showSearch
                    optionFilterProp="label"
                    placeholder={sourceBaseView ? '从来源视图列选择' : '来源视图解析中'}
                    disabled={!sourceBaseView}
                    loading={viewColumnsQuery.isLoading}
                    options={sourceColumnOptions}
                  />
                </Form.Item>
              ))}
              <Form.Item noStyle shouldUpdate={(prev, next) => prev.reverseBaseOriginal !== next.reverseBaseOriginal}>
                {({ getFieldValue }) =>
                  getFieldValue('reverseBaseOriginal') === true ? (
                    <Panel title="冲销三属性（§6.5）" padded>
                      <Form.Item
                        label="正向事件引用"
                        name="forwardEventId"
                        rules={[{ required: true, message: '请选择正向事件' }]}
                        extra="须为已冻结的正向事件（冻结校验拦截未冻结引用）"
                      >
                        <Select
                          showSearch
                          optionFilterProp="label"
                          placeholder="选择已冻结的正向事件"
                          loading={forwardCandidatesQuery.isLoading}
                          options={forwardCandidates.map((row) => ({
                            value: row.id as number,
                            label: `${row.code ?? ''} ${row.name ?? ''}`,
                          }))}
                          notFoundContent={<Empty image={Empty.PRESENTED_IMAGE_SIMPLE} description="暂无已冻结的正向事件（请先冻结正向事件）" />}
                        />
                      </Form.Item>
                      <Form.Item
                        label="关联键 · B 侧字段（本事件来源视图列）"
                        name="reverseKeyBField"
                        rules={[{ required: true, message: '请选择 B 侧字段' }]}
                      >
                        <Select showSearch optionFilterProp="label" options={sourceColumnOptions} placeholder="如 order_no" />
                      </Form.Item>
                      <Form.Item
                        label="关联键 · A 侧字段（正向事件来源视图列）"
                        name="reverseKeyAField"
                        rules={[{ required: true, message: '请选择 A 侧字段' }]}
                        extra={forwardBaseView ? `正向事件视图：${forwardBaseView}` : '选择正向事件后加载其视图列'}
                      >
                        <Select
                          showSearch
                          optionFilterProp="label"
                          options={forwardColumnOptions}
                          placeholder={forwardBaseView ? '如 biz_no' : '先选择正向事件'}
                          disabled={!forwardBaseView}
                          loading={forwardViewColumnsQuery.isLoading}
                        />
                      </Form.Item>
                    </Panel>
                  ) : null
                }
              </Form.Item>

              <Panel
                title="子事件（随事件整体冻结）"
                padded
                extra={
                  editorState.status === 'DRAFT' && (
                    <Button size="small" type="dashed" onClick={() => setSubEventModal({ mode: 'create' })}>
                      添加子事件
                    </Button>
                  )
                }
              >
                <Table<SubEventRow>
                  rowKey={(row) => row.id ?? row.name ?? ''}
                  size="small"
                  columns={subColumns}
                  dataSource={editorState.subEvents ?? []}
                  pagination={false}
                  locale={{ emptyText: <Empty description="暂无子事件；事件与来源一对一，分类规则按子事件绑定（包 03）" /> }}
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
            </Form>
          </Spin>
        )}
      </Drawer>

      <SubEventEditModal
        open={subEventModal !== null}
        onClose={() => setSubEventModal(null)}
        eventId={editorState?.id}
        mode={subEventModal?.mode ?? 'create'}
        initial={subEventModal?.initial}
        viewColumns={viewColumnsQuery.data ?? []}
        onSaved={() => {
          if (editorState?.id != null) void refreshEditorDetail(editorState.id);
        }}
      />

      <ReleaseHistoryDrawer
        configType="accounting_event"
        configId={historyFor?.id}
        configLabel={historyFor ? `${historyFor.code ?? ''} ${historyFor.name ?? ''}` : undefined}
        open={historyFor !== null}
        onClose={() => setHistoryFor(null)}
      />

      <ConfirmDangerModal
        open={freezeFor !== null}
        title={freezeFor ? `确认冻结会计事件「${freezeFor.code ?? ''} ${freezeFor.name ?? ''}」？` : ''}
        description="冻结为事件级整体固化：事件头、入账字段、子事件与冲销三属性一并写入不可变快照；修正须先解冻重新冻结。"
        impact={
          <>
            <ul style={{ margin: 0, paddingLeft: 20 }}>
              <li>全部内容内联写入 rule_release 快照（config_type=accounting_event），不可修改；</li>
              <li>状态 DRAFT → FROZEN，执行批将按该快照生成凭证；</li>
              <li>冻结前完整性校验未通过时返回 422（错误明细就地展示）；</li>
              <li>冲销事件校验正向事件引用存在且已冻结、关联键两侧字段存在于各自视图且类型相容。</li>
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
        confirmText="确认冻结"
        onCancel={() => {
          setFreezeFor(null);
          setActionError(null);
        }}
        onConfirm={() => {
          freezeMutation.mutate(freezeFor as AccountingEventRow);
        }}
      />

      <ConfirmDangerModal
        open={unfreezeFor !== null}
        title={unfreezeFor ? `确认解冻会计事件「${unfreezeFor.code ?? ''} ${unfreezeFor.name ?? ''}」？` : ''}
        description="解冻实际回到可编辑草稿；冻结内容已由快照保留，历史版本可查。"
        impact={
          <>
            <ul style={{ margin: 0, paddingLeft: 20 }}>
              <li>状态 FROZEN → DRAFT（原地解冻），配置恢复可编辑；</li>
              <li>已冻结快照不可变，历史执行批与凭证引用不受影响。</li>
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
        confirmText="确认解冻"
        onCancel={() => {
          setUnfreezeFor(null);
          setActionError(null);
        }}
        onConfirm={() => {
          unfreezeMutation.mutate(unfreezeFor as AccountingEventRow);
        }}
      />

      <ConfirmDangerModal
        open={deleteFor !== null}
        title={deleteFor ? `确认删除会计事件「${deleteFor.code ?? ''} ${deleteFor.name ?? ''}」？` : ''}
        impact={
          <>
            <ul style={{ margin: 0, paddingLeft: 20 }}>
              <li>物理删除，删除后不可恢复；仅 DRAFT 可删；</li>
              <li>被会计分类引用或已冻结版本存在时后端拒绝删除。</li>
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
        open={deleteSubFor !== null}
        title={deleteSubFor ? `确认删除子事件「${deleteSubFor.name ?? ''}」？` : ''}
        impact={
          <>
            <ul style={{ margin: 0, paddingLeft: 20 }}>
              <li>物理删除该子事件行，删除后不可恢复；</li>
              <li>被会计分类绑定的子事件后端拒绝删除。</li>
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
          setDeleteSubFor(null);
          setActionError(null);
        }}
        onConfirm={() => {
          deleteSubMutation.mutate(deleteSubFor as SubEventRow);
        }}
      />
    </PageShell>
  );
}

export default AccountingEventListPage;
