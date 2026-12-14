import { useMutation, useQuery, useQueryClient, keepPreviousData } from '@tanstack/react-query';
import {
  Button,
  DatePicker,
  Drawer,
  Form,
  Input,
  Modal,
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
import ErrorAlert from '@/components/ErrorAlert';
import { RowAction, RowActions } from '@/components/RowAction';
import PageShell from '@/components/PageShell';
import Panel from '@/components/Panel';
import ConfirmDangerModal from '@/components/ConfirmDangerModal/ConfirmDangerModal';
import ConditionTreeEditor from '@/components/ConditionTreeEditor';
import type {
  ConditionFieldType,
  ConditionGroupNode,
  ConditionLogic,
  ConditionOperator,
} from '@/components/ConditionTreeEditor';
import {
  createConditionTree,
  isNoValueOperator,
  OPERATOR_LABELS,
} from '@/components/ConditionTreeEditor';
import StatusTag from '@/components/StatusTag';
import ServerPagination from '@/components/server-list/ServerPagination';
import { ListEmptyState, TableColumnSettings, useColumnSettings } from '@/components/server-list';
import ReleaseHistoryDrawer from '../components/ReleaseHistoryDrawer';
import SamplePreviewDrawer from '../components/SamplePreviewDrawer';

/** fieldType 契约类型为 string，条件树编辑器按 ConditionFieldType 过滤操作符，此处收窄 */
type FilterGroupRow = components['schemas']['FilterGroupResponse'];
type FilterGroupPage = components['schemas']['PageResponseFilterGroupResponse'];
type FilterConditionRow = components['schemas']['FilterConditionResponse'];
type FilterFieldMetaRow = components['schemas']['FilterFieldMetaResponse'] & {
  fieldName: string;
  fieldType?: ConditionFieldType;
};

/** 创建命令的 requestId 幂等键：优先 crypto.randomUUID，旧环境回退时间戳 + 随机串 */
function generateRequestId(): string {
  if (typeof crypto !== 'undefined' && typeof crypto.randomUUID === 'function') {
    return crypto.randomUUID();
  }
  return `req-${Date.now()}-${Math.random().toString(36).slice(2, 10)}`;
}

/** 状态字典（与 rule 模块 ConfigStatus 一致） */
const LOGIC_OPTIONS = [
  { value: 'AND', label: '且（AND）' },
  { value: 'OR', label: '或（OR）' },
];

/** 树加载所需的全量条件组（单页上限 200，足够配置期使用） */
const ALL_GROUPS_PAGE_SIZE = 200;

/** antd Table 排序方向（rc-table SortOrder 的表头激活子集） */
type AntdSortOrder = 'ascend' | 'descend';

/** 排序白名单（契约 GET /api/v1/filter-groups，ADR-0010）：页面仅发送白名单键；rowVersion/updatedAt 无对应列，仅兜底脏 URL */
type FilterGroupSortField = 'code' | 'name' | 'status' | 'rowVersion' | 'updatedAt';

const FILTER_GROUP_SORT_FIELDS = new Set<string>(['code', 'name', 'status', 'rowVersion', 'updatedAt']);

/** 列设置元数据（《规范》§8.4）：主标识列（编码）与操作列不可隐藏；须与下方 columns 的列集合保持同步 */
const FILTER_GROUP_COLUMN_META = [
  { key: 'code', title: '编码', alwaysVisible: true },
  { key: 'name', title: '名称' },
  { key: 'logic', title: '逻辑' },
  { key: 'status', title: '状态' },
  { key: 'period', title: '有效期' },
  { key: 'actions', title: '操作', alwaysVisible: true },
] as const;

function pageFilterGroups(params: {
  code?: string;
  name?: string;
  page?: number;
  pageSize?: number;
  sortField?: FilterGroupSortField;
  sortOrder?: 'asc' | 'desc';
}): Promise<FilterGroupPage> {
  return httpClient.get<FilterGroupPage>('/api/v1/filter-groups', { query: params });
}

function fetchAllGroups(): Promise<FilterGroupPage> {
  return httpClient.get<FilterGroupPage>('/api/v1/filter-groups', {
    query: { page: 1, pageSize: ALL_GROUPS_PAGE_SIZE },
  });
}

function fetchGroupConditions(groupId: number): Promise<FilterConditionRow[]> {
  return httpClient.get<FilterConditionRow[]>(`/api/v1/filter-groups/${groupId}/conditions`);
}

function fetchFilterFields(): Promise<FilterFieldMetaRow[]> {
  return httpClient.get<FilterFieldMetaRow[]>('/api/v1/filter-fields');
}

function createGroup(payload: components['schemas']['FilterGroupCreateRequest']): Promise<FilterGroupRow> {
  return httpClient.post<FilterGroupRow>('/api/v1/filter-groups', { body: payload });
}

function updateGroup(id: number, payload: components['schemas']['FilterGroupUpdateRequest']): Promise<FilterGroupRow> {
  return httpClient.put<FilterGroupRow>(`/api/v1/filter-groups/${id}`, { body: payload });
}

function deleteGroup(id: number): Promise<undefined> {
  return httpClient.delete<undefined>(`/api/v1/filter-groups/${id}`);
}

function createCondition(
  groupId: number,
  payload: { fieldName: string; operator: string; value?: string | null; displayOrder?: number },
): Promise<FilterConditionRow> {
  return httpClient.post<FilterConditionRow>(`/api/v1/filter-groups/${groupId}/conditions`, {
    body: payload,
  });
}

function deleteCondition(groupId: number, conditionId: number): Promise<undefined> {
  return httpClient.delete<undefined>(`/api/v1/filter-groups/${groupId}/conditions/${conditionId}`);
}

function parsePage(search: URLSearchParams): { page: number; pageSize: number } {
  const page = Number.parseInt(search.get('page') ?? '', 10);
  const pageSize = Number.parseInt(search.get('pageSize') ?? '', 10);
  return {
    page: Number.isFinite(page) && page > 0 ? page : 1,
    pageSize: Number.isFinite(pageSize) && pageSize > 0 ? pageSize : 20,
  };
}

function periodText(row: FilterGroupRow): string {
  const from = row.effectiveFrom ?? '—';
  const to = row.effectiveTo ? `, ${row.effectiveTo})` : ', ∞)';
  return `[${from}${to}`;
}

interface HeadFormValues {
  code: string;
  name: string;
  logic: string;
  effectiveRange?: [Dayjs | null, Dayjs | null] | null;
}

function toRange(group: FilterGroupRow): [Dayjs, Dayjs | null] | undefined {
  if (!group.effectiveFrom) return undefined;
  return [dayjs(group.effectiveFrom), group.effectiveTo ? dayjs(group.effectiveTo) : null];
}

/** 树内节点（编辑抽屉装载时使用） */
interface EditorState {
  group: FilterGroupRow;
  tree: ConditionGroupNode;
  /** 头组既有叶子条件（保存时清除重建用） */
  loadedConditions: FilterConditionRow[];
  /** 全量条件组（定位头组子组并级联删除用） */
  loadedAllGroups: FilterGroupRow[];
}

/** 契约校验：叶子须选字段/操作符，值按操作符补齐（与后端 validateCondition 口径一致） */
function validateTree(node: ConditionGroupNode): string | null {
  for (const child of node.children) {
    if (child.kind === 'group') {
      const err = validateTree(child);
      if (err) return err;
      continue;
    }
    if (!child.fieldName) return '存在未选择字段的条件';
    if (!child.operator) return `字段 ${child.fieldName} 存在未选择操作符的条件`;
    if (!isNoValueOperator(child.operator) && !child.value?.trim()) {
      return `字段 ${child.fieldName} 的「${OPERATOR_LABELS[child.operator]}」条件缺少条件值`;
    }
    if (child.operator === 'BETWEEN') {
      const parts = (child.value ?? '').split(',');
      if (parts.length !== 2 || parts.some((part) => !part.trim())) {
        return `字段 ${child.fieldName} 的「介于」条件须填写两个值`;
      }
    }
    if (child.operator === 'IN' && (child.value ?? '').split(',').some((part) => !part.trim())) {
      return `字段 ${child.fieldName} 的「属于」条件存在空值`;
    }
  }
  return null;
}

/** 从后端组装子树：头组 + 其叶子条件 + 递归子组 */
async function buildTree(
  group: FilterGroupRow,
  allGroups: FilterGroupRow[],
  prefetched?: FilterConditionRow[],
): Promise<ConditionGroupNode> {
  const conditions = prefetched ?? (await fetchGroupConditions(group.id as number));
  const children = conditions.map<ConditionGroupNode['children'][number]>((condition) => ({
    kind: 'leaf',
    id: `c${condition.id}`,
    fieldName: condition.fieldName,
    operator: condition.operator as ConditionOperator,
    value: condition.value ?? undefined,
  }));
  for (const child of allGroups.filter((g) => g.parentGroupId === group.id)) {
    children.push(await buildTree(child, allGroups));
  }
  return { kind: 'group', id: `g${group.id}`, logic: (group.logic as ConditionLogic) ?? 'AND', children };
}

/** 级联删除子组（先删叶子子组再删头，避免后端「存在子组」409） */
async function deleteGroupCascade(groupId: number, allGroups: FilterGroupRow[]): Promise<void> {
  for (const child of allGroups.filter((g) => g.parentGroupId === groupId)) {
    await deleteGroupCascade(child.id as number, allGroups);
  }
  await deleteGroup(groupId);
}

interface GroupContext {
  code: string;
  name: string;
  effectiveFrom: string;
  effectiveTo?: string | null;
}

function FilterGroupListPage() {
  const [searchParams, setSearchParams] = useSearchParams();
  const codeLike = searchParams.get('code') ?? '';
  const nameLike = searchParams.get('name') ?? '';
  const { page, pageSize } = parsePage(searchParams);
  // 排序状态进 URL（§8.3 / ADR-0010）：非法值视为未排序（页面只发白名单键，此处兜底脏 URL）
  const sortFieldParam = searchParams.get('sortField');
  const sortField =
    sortFieldParam && FILTER_GROUP_SORT_FIELDS.has(sortFieldParam)
      ? (sortFieldParam as FilterGroupSortField)
      : undefined;
  const sortOrderParam = searchParams.get('sortOrder');
  const sortOrder = sortOrderParam === 'asc' || sortOrderParam === 'desc' ? sortOrderParam : undefined;
  // 列设置偏好（§8.4）：localStorage 键 fmp4-cols.filter-groups，脏数据/超集安全回退全显
  const { hiddenKeys, toggleColumn, resetToDefault } = useColumnSettings('filter-groups', FILTER_GROUP_COLUMN_META);

  const [createOpen, setCreateOpen] = useState(false);
  const [editorState, setEditorState] = useState<EditorState | null>(null);
  const [historyFor, setHistoryFor] = useState<FilterGroupRow | null>(null);
  const [previewFor, setPreviewFor] = useState<FilterGroupRow | null>(null);
  const [editorLoading, setEditorLoading] = useState(false);
  const [actionError, setActionError] = useState<ApiError | null>(null);
  const [deleteFor, setDeleteFor] = useState<FilterGroupRow | null>(null);
  const [createForm] = Form.useForm<HeadFormValues>();
  const [headForm] = Form.useForm<HeadFormValues>();
  const queryClient = useQueryClient();
  const [messageApi, messageContextHolder] = message.useMessage();

  const listQuery = useQuery({
    queryKey: ['filterGroups', codeLike, nameLike, page, pageSize, sortField, sortOrder],
    queryFn: () =>
      pageFilterGroups({
        code: codeLike || undefined,
        name: nameLike || undefined,
        page,
        pageSize,
        sortField,
        sortOrder,
      }),
    placeholderData: keepPreviousData,
  });

  const fieldsQuery = useQuery({
    queryKey: ['filterFields'],
    queryFn: fetchFilterFields,
    staleTime: 5 * 60_000,
  });

  const listRows = listQuery.data?.list ?? [];
  // 空态两态判定（§8.6）：仅 code/name 属筛选条件（page/pageSize/sortField 不算）
  const hasFilter = codeLike !== '' || nameLike !== '';

  const deleteMutation = useMutation({
    mutationFn: deleteGroup,
    onSuccess: () => {
      messageApi.success('条件组已删除', 1);
      setActionError(null);
      queryClient.invalidateQueries({ queryKey: ['filterGroups'] });
    },
    onError: (error: Error) =>
      setActionError(
        error instanceof ApiError
          ? error
          : new ApiError(0, { code: 'COMMON_INTERNAL_ERROR', message: error.message }),
      ),
  });

  const createMutation = useMutation({
    mutationFn: createGroup,
    onSuccess: (created) => {
      messageApi.success('条件组已创建，请继续配置条件树', 2);
      setCreateOpen(false);
      setActionError(null);
      createForm.resetFields();
      queryClient.invalidateQueries({ queryKey: ['filterGroups'] });
      openEditor(created);
    },
    onError: (error: Error) =>
      setActionError(
        error instanceof ApiError
          ? error
          : new ApiError(0, { code: 'COMMON_INTERNAL_ERROR', message: error.message }),
      ),
  });

  const saveMutation = useMutation({
    mutationFn: saveEditor,
    onSuccess: () => {
      messageApi.success('条件组已保存', 1);
      setEditorState(null);
      setActionError(null);
      queryClient.invalidateQueries({ queryKey: ['filterGroups'] });
    },
    onError: (error: Error) =>
      setActionError(
        error instanceof ApiError
          ? error
          : new ApiError(0, { code: 'COMMON_INTERNAL_ERROR', message: error.message }),
      ),
  });

  async function openEditor(group: FilterGroupRow) {
    setActionError(null);
    setEditorLoading(true);
    try {
      const [allPage, conditions] = await Promise.all([fetchAllGroups(), fetchGroupConditions(group.id as number)]);
      const allGroups = allPage.list ?? [];
      const tree = await buildTree(group, allGroups, conditions);
      setEditorState({ group, tree, loadedConditions: conditions, loadedAllGroups: allGroups });
    } catch (error) {
      messageApi.error((error as Error).message);
    } finally {
      setEditorLoading(false);
    }
  }

  const openCreate = () => {
    setActionError(null);
    setCreateOpen(true);
  };

  // 编辑抽屉打开后同步头表单初始值（Drawer 内容随 open 挂载，须在挂载后回填）
  useEffect(() => {
    if (editorState) {
      headForm.setFieldsValue({
        code: editorState.group.code,
        name: editorState.group.name,
        logic: editorState.group.logic ?? 'AND',
        effectiveRange: toRange(editorState.group),
      });
    }
  }, [editorState, headForm]);

  /** 白名单列的排序三态配置（§8.4 / ADR-0010）：受控 sortOrder 由 URL 反推，刷新后排序态完整恢复 */
  const sortProps = (field: FilterGroupSortField) => ({
    sorter: true as const,
    sortDirections: ['ascend', 'descend'] as AntdSortOrder[],
    sortOrder: (sortField === field ? (sortOrder === 'desc' ? 'descend' : 'ascend') : null) as AntdSortOrder | null,
  });

  const handleTableChange: TableProps<FilterGroupRow>['onChange'] = (pagination, filters, sorter) => {
    // 排序三态写入 URL（§8.4 / ADR-0010）：ascend→asc、descend→desc、取消→清两参；排序变更页码归 1（§8.7）
    void pagination;
    void filters;
    const next = new URLSearchParams(searchParams);
    const active = Array.isArray(sorter) ? sorter[0] : sorter;
    const field =
      typeof active?.field === 'string' && FILTER_GROUP_SORT_FIELDS.has(active.field) ? active.field : undefined;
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

  async function saveEditor(head: HeadFormValues): Promise<void> {
    const state = editorState;
    if (!state) return;
    const effectiveFrom = head.effectiveRange?.[0]?.format('YYYY-MM-DD');
    if (!effectiveFrom) {
      throw new Error('请选择生效日期');
    }
    const effectiveTo = head.effectiveRange?.[1]?.format('YYYY-MM-DD') ?? undefined;

    // 1. 更新头（携带 rowVersion 乐观锁）
    await updateGroup(state.group.id as number, {
      code: head.code,
      name: head.name,
      logic: head.logic,
      effectiveFrom,
      effectiveTo,
      rowVersion: state.group.rowVersion ?? 0,
    });

    // 2. 清除头组既有子树（新组此处为空集；编辑时删除后重建，避免残留旧条件）
    for (const condition of state.loadedConditions) {
      await deleteCondition(state.group.id as number, condition.id as number);
    }
    for (const child of state.loadedAllGroups.filter((g) => g.parentGroupId === state.group.id)) {
      await deleteGroupCascade(child.id as number, state.loadedAllGroups);
    }

    // 3. 重建子树
    await createChildren(state.group.id as number, state.tree, {
      code: head.code,
      name: head.name,
      effectiveFrom,
      effectiveTo,
    });
  }

  async function createChildren(parentId: number, node: ConditionGroupNode, ctx: GroupContext): Promise<void> {
    let leafIndex = 0;
    let groupIndex = 0;
    for (const child of node.children) {
      if (child.kind === 'group') {
        groupIndex += 1;
        const childCtx: GroupContext = {
          code: `${ctx.code}_G${groupIndex}`,
          name: `${ctx.name} · 子组${groupIndex}`,
          effectiveFrom: ctx.effectiveFrom,
          effectiveTo: ctx.effectiveTo,
        };
        const created = await createGroup({
          code: childCtx.code,
          name: childCtx.name,
          logic: child.logic,
          parentGroupId: parentId,
          effectiveFrom: childCtx.effectiveFrom,
          effectiveTo: childCtx.effectiveTo ?? undefined,
          requestId: generateRequestId(),
        });
        await createChildren(created.id as number, child, childCtx);
      } else {
        await createCondition(parentId, {
          fieldName: child.fieldName as string,
          operator: child.operator as string,
          value: child.value ?? null,
          displayOrder: leafIndex * 10,
        });
        leafIndex += 1;
      }
    }
  }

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

  const handleCreate = (values: HeadFormValues) => {
    const effectiveFrom = values.effectiveRange?.[0]?.format('YYYY-MM-DD');
    if (!effectiveFrom) {
      messageApi.error('请选择生效日期');
      return;
    }
    createMutation.mutate({
      code: values.code,
      name: values.name,
      logic: values.logic ?? 'AND',
      effectiveFrom,
      effectiveTo: values.effectiveRange?.[1]?.format('YYYY-MM-DD') ?? undefined,
      requestId: generateRequestId(),
    });
  };

  const handleSave = async () => {
    const state = editorState;
    if (!state) return;
    const treeError = validateTree(state.tree);
    if (treeError) {
      messageApi.error(treeError);
      return;
    }
    try {
      const head = await headForm.validateFields();
      saveMutation.mutate(head);
    } catch {
      // 头表单校验失败时 AntD 已在表单内展示错误
    }
  };

  const columns: TableProps<FilterGroupRow>['columns'] = [
    {
      title: '编码',
      dataIndex: 'code',
      key: 'code',
      width: 220,
      ...sortProps('code'),
      // 编码类一键复制（§8.4）
      render: (value: string | undefined) => <Typography.Text copyable>{value}</Typography.Text>,
    },
    { title: '名称', dataIndex: 'name', key: 'name', width: 200, ...sortProps('name') },
    {
      title: '逻辑',
      dataIndex: 'logic',
      key: 'logic',
      width: 100,
      render: (value: string | undefined) => (value === 'OR' ? '或（OR）' : '且（AND）'),
    },
    {
      title: '状态',
      dataIndex: 'status',
      key: 'status',
      width: 100,
      // 状态列居中对齐（§8.4）
      align: 'center',
      ...sortProps('status'),
      render: (status: string | undefined) => <StatusTag status={status ?? ''} />,
    },
    { title: '有效期', key: 'period', width: 240, render: (_, row) => periodText(row) },
    {
      // 列设置齿轮置于操作列表头内居右（§8.4，2026-12-13 用户验收修订）：偏好持久化 fmp4-cols.filter-groups
      title: (
        <span className="fmp4-col-head-actions">
          操作
          <TableColumnSettings
            options={FILTER_GROUP_COLUMN_META}
            hiddenKeys={hiddenKeys}
            onToggle={toggleColumn}
            onResetToDefault={resetToDefault}
          />
        </span>
      ),
      key: 'actions',
      /* 操作列固定宽度防换行（§8.4 增补）：按 4 个行按钮估宽 */
      width: 300,
      // 操作列固定右侧（§8.4），配合 scroll.x
      fixed: 'right',
      render: (_, row) => (
        <RowActions>
          <RowAction tone="edit" onClick={() => openEditor(row)}>
            编辑
          </RowAction>
          <RowAction onClick={() => setPreviewFor(row)}>
            样本预览
          </RowAction>
          <RowAction onClick={() => setHistoryFor(row)}>
            版本历史
          </RowAction>
          <RowAction
            tone="danger"
            onClick={() => {
              setActionError(null);
              setDeleteFor(row);
            }}
          >
            删除
          </RowAction>
        </RowActions>
      ),
    },
  ];

  // 列设置过滤（§8.4）：以 hiddenKeys 过滤传入 Table 的 columns
  const tableColumns = columns.filter((c) => !hiddenKeys.has(String(c.key)));

  return (
    <PageShell
      title="条件组配置"
      description="AND/OR 条件树与类型化操作符；条件组可被数据规则、事件来源等配置引用。"
      // 固定可视区（§8.4 增补）：页面占满视口剩余高度，表格体在面板内滚动
      fill
      // 主操作全页唯一置于页头右侧（§8.3）
      extra={
        <Button
          type="primary"
          ghost
          onClick={openCreate}
        >
          新建条件组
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
        <Table<FilterGroupRow>
          size="small"
          rowKey={(row) => row.id ?? row.code ?? ''}
          columns={tableColumns}
          dataSource={listRows}
          loading={listQuery.isFetching}
          scroll={
            // 固定可视区（§8.4 增补）：scroll.y 仅用于触发 rc-table 固定表头模式，
            // 表格体实际高度由 skin `.fmp4-page-shell--fill` 的 flex 链接管
            { x: 1160, y: 240 }
          }
          onChange={handleTableChange}
          locale={{
            // 空态两态（§8.6）：URL 存在任一筛选条件且结果空 → no-result；无条件且空 → no-data 引导新建
            emptyText: hasFilter ? (
              <ListEmptyState type="no-result" onReset={handleReset} />
            ) : (
              <ListEmptyState type="no-data" actionLabel="新建条件组" onAction={openCreate} />
            ),
          }}
          pagination={false}
        />
        <ServerPagination
          page={page}
          pageSize={pageSize}
          total={listQuery.data?.total ?? 0}
          onChange={(nextPage, nextPageSize) => {
            const next = new URLSearchParams(searchParams);
            if (nextPage > 1) next.set('page', String(nextPage));
            else next.delete('page');
            if (nextPageSize !== 20) next.set('pageSize', String(nextPageSize));
            else next.delete('pageSize');
            setSearchParams(next);
          }}
        />
      </Panel>

      <Modal
        title="新建条件组"
        open={createOpen}
        onCancel={() => {
          setCreateOpen(false);
          setActionError(null);
        }}
        onOk={() => createForm.submit()}
        confirmLoading={createMutation.isPending}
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
        <Form<HeadFormValues>
          form={createForm}
          layout="vertical"
          onFinish={handleCreate}
          initialValues={{ logic: 'AND' }}
          style={{ marginTop: 16 }}
        >
          <Form.Item label="条件组编码" name="code" rules={[{ required: true, message: '请输入条件组编码' }]}>
            <Input placeholder="如 PAY_ORDER_FILTER" />
          </Form.Item>
          <Form.Item label="条件组名称" name="name" rules={[{ required: true, message: '请输入条件组名称' }]}>
            <Input placeholder="如 付款单筛选" />
          </Form.Item>
          <Form.Item label="组内逻辑" name="logic" rules={[{ required: true }]}>
            <Select options={LOGIC_OPTIONS} />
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
        title={editorState ? `条件组编辑 · ${editorState.group.code ?? ''} ${editorState.group.name ?? ''}` : '条件组编辑'}
        open={editorState !== null}
        onClose={() => {
          setEditorState(null);
          setActionError(null);
        }}
        width={880}
      >
        <Spin spinning={editorLoading}>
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
          <Form<HeadFormValues>
            form={headForm}
            layout="inline"
            initialValues={{ logic: 'AND' }}
            style={{ rowGap: 12, marginBottom: 16 }}
          >
            <Form.Item label="编码" name="code" rules={[{ required: true, message: '请输入条件组编码' }]}>
              <Input placeholder="如 PAY_ORDER_FILTER" style={{ width: 180 }} />
            </Form.Item>
            <Form.Item label="名称" name="name" rules={[{ required: true, message: '请输入条件组名称' }]}>
              <Input placeholder="如 付款单筛选" style={{ width: 180 }} />
            </Form.Item>
            <Form.Item label="逻辑" name="logic" rules={[{ required: true }]}>
              <Select options={LOGIC_OPTIONS} style={{ width: 130 }} />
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
              <DatePicker.RangePicker format="YYYY-MM-DD" allowEmpty={[false, true]} />
            </Form.Item>
          </Form>

          {fieldsQuery.isLoading ? (
            <div style={{ display: 'flex', justifyContent: 'center', padding: 48 }}>
              <Spin />
            </div>
          ) : (
            <ConditionTreeEditor
              fields={fieldsQuery.data ?? []}
              value={editorState?.tree ?? createConditionTree('AND')}
              onChange={(tree) => setEditorState((s) => (s ? { ...s, tree } : s))}
            />
          )}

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
      </Drawer>

      <ReleaseHistoryDrawer
        configType="filter_group"
        configId={historyFor?.id}
        configLabel={historyFor ? `${historyFor.code ?? ''} ${historyFor.name ?? ''}` : undefined}
        open={historyFor !== null}
        onClose={() => setHistoryFor(null)}
      />

      <SamplePreviewDrawer
        configType="filter_group"
        configId={previewFor?.id}
        configLabel={previewFor ? `${previewFor.code ?? ''} ${previewFor.name ?? ''}` : undefined}
        open={previewFor !== null}
        onClose={() => setPreviewFor(null)}
      />

      <ConfirmDangerModal
        open={deleteFor !== null}
        title={
          deleteFor
            ? `确认删除条件组「${deleteFor.code ?? ''} ${deleteFor.name ?? ''}」？`
            : ''
        }
        impact={
          <>
            将同时删除其全部叶子条件；存在子组时后端拒绝删除。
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
    </PageShell>
  );
}

export default FilterGroupListPage;
