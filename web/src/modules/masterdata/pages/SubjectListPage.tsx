import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import {
    DownOutlined,
    EllipsisOutlined,
    PlusOutlined,
    RightOutlined,
    SearchOutlined,
    UploadOutlined,
} from '@ant-design/icons';
import {
  Button,
  DatePicker,
  Dropdown,
  Empty,
  Form,
  Input,
  Modal,
  Select,
  Space,
  Spin,
  Table,
  TreeSelect,
  Typography,
  Upload,
  message,
} from 'antd';
import type { TableProps, UploadFile, UploadProps } from 'antd';
import dayjs, { type Dayjs } from 'dayjs';
import { useEffect, useMemo, useState } from 'react';
import { useSearchParams } from 'react-router-dom';

import { ApiError, httpClient } from '@/api/client';
import { withCsrfHeaders } from '@/api/csrf';
import type { ErrorResponse } from '@/api/client';
import type { components } from '@/api/schema';
import ConfirmDangerModal from '@/components/ConfirmDangerModal/ConfirmDangerModal';
import ErrorAlert from '@/components/ErrorAlert';
import { RowAction, RowActions } from '@/components/RowAction';
import { ListEmptyState } from '@/components/server-list';
import PageShell from '@/components/PageShell';
import Panel from '@/components/Panel';
import StatusTag from '@/components/StatusTag';

/** 科目树节点：children 在契约中为 unknown[]，此处递归收窄为页面树转换所需类型 */
type SubjectTreeNode = components['schemas']['SubjectTreeNode'] & {
    children?: SubjectTreeNode[];
};

type SubjectImportResult = components['schemas']['SubjectImportResult'];
type SubjectImportRow = components['schemas']['Row'];
type SubjectCreatePayload = components['schemas']['SubjectCreateRequest'];
type SubjectUpdatePayload = components['schemas']['SubjectUpdateRequest'];
type SubjectStatusPayload = components['schemas']['SubjectStatusRequest'];

/** 创建命令的 requestId 幂等键：优先 crypto.randomUUID，旧环境回退时间戳 + 随机串 */
function generateRequestId(): string {
    if (typeof crypto !== 'undefined' && typeof crypto.randomUUID === 'function') {
        return crypto.randomUUID();
    }
    return `req-${Date.now()}-${Math.random().toString(36).slice(2, 10)}`;
}

/** 查询科目树（GET /api/v1/subjects/tree） */
function fetchSubjectTree(): Promise<SubjectTreeNode[]> {
    return httpClient.get<SubjectTreeNode[]>('/api/v1/subjects/tree');
}

function createSubject(payload: SubjectCreatePayload): Promise<SubjectTreeNode> {
    return httpClient.post<SubjectTreeNode>('/api/v1/subjects', { body: payload });
}

function updateSubject(id: number, payload: SubjectUpdatePayload): Promise<SubjectTreeNode> {
    return httpClient.put<SubjectTreeNode>(`/api/v1/subjects/${id}`, { body: payload });
}

function freezeSubject(id: number, rowVersion: number): Promise<SubjectTreeNode> {
    return httpClient.put<SubjectTreeNode>(`/api/v1/subjects/${id}/freeze`, {
        body: { rowVersion } satisfies SubjectStatusPayload,
    });
}

function unfreezeSubject(id: number, rowVersion: number): Promise<SubjectTreeNode> {
    return httpClient.put<SubjectTreeNode>(`/api/v1/subjects/${id}/unfreeze`, {
        body: { rowVersion } satisfies SubjectStatusPayload,
    });
}

function deleteSubject(id: number): Promise<void> {
    return httpClient.delete<void>(`/api/v1/subjects/${id}`);
}

/** 批量导入：multipart/form-data（httpClient 仅支持 JSON，这里用原生 fetch 组装 FormData；CSRF 头注入见 withCsrfHeaders） */
async function importSubjects(file: File): Promise<SubjectImportResult> {
    const base = import.meta.env.VITE_API_BASE_URL ?? '';
    const url = new URL(base + '/api/v1/subjects/import', window.location.origin).toString();
    const formData = new FormData();
    formData.append('file', file);
    const response = await fetch(url, {
        method: 'POST',
        headers: withCsrfHeaders('POST'),
        body: formData,
        credentials: 'same-origin',
    });
    const text = await response.text();
    const body = text ? (JSON.parse(text) as unknown) : undefined;
    if (!response.ok) {
        const errorBody: ErrorResponse =
            body && typeof body === 'object' && 'code' in body
                ? (body as ErrorResponse)
                : { code: 'COMMON_INTERNAL_ERROR', message: `请求失败（HTTP ${response.status}）` };
        throw new ApiError(response.status, errorBody);
    }
    return body as SubjectImportResult;
}

/** 下载导入模板：由浏览器触发 CSV 下载 */
function downloadSubjectTemplate() {
    const base = import.meta.env.VITE_API_BASE_URL ?? '';
    const url = new URL(base + '/api/v1/subjects/import-template', window.location.origin).toString();
    const anchor = document.createElement('a');
    anchor.href = url;
    anchor.download = 'subject-import-template.csv';
    document.body.appendChild(anchor);
    anchor.click();
    document.body.removeChild(anchor);
}

const ATTRIBUTE_OPTIONS = [
    { value: 'ASSET', label: '资产类（ASSET）' },
    { value: 'LIABILITY', label: '负债类（LIABILITY）' },
    { value: 'COMMON', label: '共同类（COMMON）' },
    { value: 'EQUITY', label: '所有者权益类（EQUITY）' },
    { value: 'PROFIT', label: '损益类（PROFIT）' },
    { value: 'COST', label: '成本类（COST）' },
];

const BALANCE_DIRECTION_OPTIONS = [
    { value: 'DEBIT', label: '借方（DEBIT）' },
    { value: 'CREDIT', label: '贷方（CREDIT）' },
];

const CURRENCY_OPTIONS = [
    { value: 'CNY', label: '人民币（CNY）' },
    { value: 'USD', label: '美元（USD）' },
    { value: 'HKD', label: '港币（HKD）' },
    { value: 'EUR', label: '欧元（EUR）' },
    { value: 'JPY', label: '日元（JPY）' },
];

const LEVEL_OPTIONS = [
    { value: 1, label: '一级' },
    { value: 2, label: '二级' },
    { value: 3, label: '三级' },
];

const SUBJECT_STATUS_OPTIONS = [
    { value: 'DRAFT', label: '正常' },
    { value: 'FROZEN', label: '已冻结' },
];

interface FilterValues {
    code?: string;
    name?: string;
    status?: string;
}

/** 空树常量：稳定引用，避免 useMemo 依赖在每次渲染时变化 */
const EMPTY_TREE: SubjectTreeNode[] = [];

function matches(node: SubjectTreeNode, code: string, name: string, status: string): boolean {
    const codeHit = !code || (node.code ?? '').toLowerCase().includes(code.toLowerCase());
    const nameHit = !name || (node.name ?? '').toLowerCase().includes(name.toLowerCase());
    const statusHit = !status || node.status === status;
    return codeHit && nameHit && statusHit;
}

/** 按编码/名称/状态过滤科目树；命中子节点时保留其祖先链路 */
function filterTree(nodes: SubjectTreeNode[], code: string, name: string, status: string): SubjectTreeNode[] {
    if (!code && !name && !status) {
        return nodes;
    }
    const result: SubjectTreeNode[] = [];
    for (const node of nodes) {
        const children = filterTree(node.children ?? [], code, name, status);
        if (matches(node, code, name, status) || children.length > 0) {
            result.push({ ...node, children });
        }
    }
    return result;
}

function findSubjectNode(nodes: SubjectTreeNode[], id: number): SubjectTreeNode | null {
    for (const node of nodes) {
        if (node.id === id) {
            return node;
        }
        const found = findSubjectNode(node.children ?? [], id);
        if (found) {
            return found;
        }
    }
    return null;
}

/** 科目展示名：编码 + 名称，空则占位 */
function subjectLabel(node: SubjectTreeNode): string {
    return `${node.code ?? ''} ${node.name ?? ''}`.trim() || '未命名科目';
}

/** 展开受控用的可展开节点 key 集合（有子节点的节点；与 Table rowKey 同口径的字符串 key） */
function collectExpandableKeys(nodes: SubjectTreeNode[]): string[] {
    const keys: string[] = [];
    for (const node of nodes) {
        if ((node.children?.length ?? 0) > 0 && node.id != null) {
            keys.push(String(node.id));
            keys.push(...collectExpandableKeys(node.children ?? []));
        }
    }
    return keys;
}

interface TreeSelectNode {
    value: number;
    title: string;
    children?: TreeSelectNode[];
}

function toTreeSelectData(nodes: SubjectTreeNode[]): TreeSelectNode[] {
    return nodes.map((node) => ({
        value: node.id ?? -1,
        title: `${node.code ?? ''} ${node.name ?? ''}`.trim() || '未命名科目',
        children: toTreeSelectData(node.children ?? []),
    }));
}

interface SubjectFormValues {
    parentId?: number | null;
    code: string;
    name: string;
    nameEn?: string;
    level: number;
    attribute: string;
    balanceDirection: string;
    currency: string;
    effectiveFrom: Dayjs;
    effectiveTo?: Dayjs | null;
    remark?: string;
}

function SubjectListPage() {
    const [searchParams, setSearchParams] = useSearchParams();
    const code = searchParams.get('code') ?? '';
    const name = searchParams.get('name') ?? '';
    const status = searchParams.get('status') ?? '';

    const queryClient = useQueryClient();
    const [messageApi, messageContextHolder] = message.useMessage();
    const [formOpen, setFormOpen] = useState(false);
    const [editing, setEditing] = useState<SubjectTreeNode | null>(null);
    const [importOpen, setImportOpen] = useState(() => searchParams.get('import') === '1');
    const [importFileList, setImportFileList] = useState<UploadFile[]>([]);
    const [importResult, setImportResult] = useState<SubjectImportResult | null>(null);
    const [subjectForm] = Form.useForm<SubjectFormValues>();
    const [filterForm] = Form.useForm<FilterValues>();
    /** 展开态：null = 默认全展开（随筛选结果自动取全部可展开节点）；一旦手动展开/折叠即转为受控 */
    const [expandedKeys, setExpandedKeys] = useState<string[] | null>(null);
    /** 虚拟表格的滚动视口高度：随窗口高度调整，让树表撑满面板而不是固定 240px */
    const [tableScrollY, setTableScrollY] = useState(480);
    const [dangerAction, setDangerAction] = useState<{
        type: 'freeze' | 'unfreeze' | 'delete';
        node: SubjectTreeNode;
    } | null>(null);
    const [actionError, setActionError] = useState<ApiError | null>(null);

    const treeQuery = useQuery({
        queryKey: ['subjects', 'tree'],
        queryFn: fetchSubjectTree,
    });

    const treeNodes = treeQuery.data ?? EMPTY_TREE;
    // 空态两态判定（§8.6）：code/name/status 均为筛选条件
    const hasFilter = code !== '' || name !== '' || status !== '';
    const filteredTree = useMemo(
        () => filterTree(treeNodes, code, name, status),
        [treeNodes, code, name, status],
    );
    const allExpandableKeys = useMemo(() => collectExpandableKeys(filteredTree), [filteredTree]);
    const visibleExpandedKeys = expandedKeys ?? allExpandableKeys;
    const treeSelectData = useMemo(() => toTreeSelectData(treeNodes), [treeNodes]);

    useEffect(() => {
        filterForm.setFieldsValue({ code, name, status: status || undefined });
    }, [filterForm, code, name, status]);

    useEffect(() => {
        const syncScrollY = () => setTableScrollY(Math.max(240, window.innerHeight - 280));
        syncScrollY();
        window.addEventListener('resize', syncScrollY);
        return () => window.removeEventListener('resize', syncScrollY);
    }, []);

    const createMutation = useMutation({
        mutationFn: createSubject,
        onSuccess: () => {
            messageApi.success('科目已创建', 1);
            closeForm();
            queryClient.invalidateQueries({ queryKey: ['subjects', 'tree'] });
        },
        onError: (error: Error) =>
            setActionError(
                error instanceof ApiError
                    ? error
                    : new ApiError(0, { code: 'COMMON_INTERNAL_ERROR', message: error.message }),
            ),
    });

    const updateMutation = useMutation({
        mutationFn: (payload: SubjectUpdatePayload) => updateSubject(editing?.id as number, payload),
        onSuccess: () => {
            messageApi.success('科目已更新', 1);
            closeForm();
            queryClient.invalidateQueries({ queryKey: ['subjects', 'tree'] });
        },
        onError: (error: Error) =>
            setActionError(
                error instanceof ApiError
                    ? error
                    : new ApiError(0, { code: 'COMMON_INTERNAL_ERROR', message: error.message }),
            ),
    });

    const importMutation = useMutation({
        mutationFn: importSubjects,
        onSuccess: (result) => {
            setImportResult(result);
            setActionError(null);
        },
        onError: (error: Error) =>
            setActionError(
                error instanceof ApiError
                    ? error
                    : new ApiError(0, { code: 'COMMON_INTERNAL_ERROR', message: error.message }),
            ),
    });

    const freezeMutation = useMutation({
        mutationFn: (node: SubjectTreeNode) => freezeSubject(node.id as number, node.rowVersion ?? 0),
        onSuccess: () => {
            messageApi.success('科目已冻结', 1);
            setDangerAction(null);
            setActionError(null);
            queryClient.invalidateQueries({ queryKey: ['subjects', 'tree'] });
        },
        onError: (error: Error) =>
            setActionError(
                error instanceof ApiError
                    ? error
                    : new ApiError(0, { code: 'COMMON_INTERNAL_ERROR', message: error.message }),
            ),
    });

    const unfreezeMutation = useMutation({
        mutationFn: (node: SubjectTreeNode) => unfreezeSubject(node.id as number, node.rowVersion ?? 0),
        onSuccess: () => {
            messageApi.success('科目已解冻', 1);
            setDangerAction(null);
            setActionError(null);
            queryClient.invalidateQueries({ queryKey: ['subjects', 'tree'] });
        },
        onError: (error: Error) =>
            setActionError(
                error instanceof ApiError
                    ? error
                    : new ApiError(0, { code: 'COMMON_INTERNAL_ERROR', message: error.message }),
            ),
    });

    const deleteMutation = useMutation({
        mutationFn: (node: SubjectTreeNode) => deleteSubject(node.id as number),
        onSuccess: () => {
            messageApi.success('科目已删除', 1);
            setDangerAction(null);
            setActionError(null);
            queryClient.invalidateQueries({ queryKey: ['subjects', 'tree'] });
        },
        onError: (error: Error) =>
            setActionError(
                error instanceof ApiError
                    ? error
                    : new ApiError(0, { code: 'COMMON_INTERNAL_ERROR', message: error.message }),
            ),
    });

    function requestFreeze(node: SubjectTreeNode) {
        setDangerAction({ type: 'freeze', node });
    }

    function requestUnfreeze(node: SubjectTreeNode) {
        setDangerAction({ type: 'unfreeze', node });
    }

    function requestDelete(node: SubjectTreeNode) {
        setDangerAction({ type: 'delete', node });
    }

    /** 危险动作确认：await mutateAsync，错误已由各 mutation onError 统一提示 */
    async function confirmDanger() {
        if (!dangerAction) return;
        const { type, node } = dangerAction;
        try {
            if (type === 'freeze') {
                await freezeMutation.mutateAsync(node);
            } else if (type === 'unfreeze') {
                await unfreezeMutation.mutateAsync(node);
            } else {
                await deleteMutation.mutateAsync(node);
            }
        } catch {
            // 错误已由 mutation onError 提示
        }
    }

    function dangerTitle() {
        if (!dangerAction) return '';
        const label = subjectLabel(dangerAction.node);
        if (dangerAction.type === 'freeze') return `确认冻结科目「${label}」？`;
        if (dangerAction.type === 'unfreeze') return `确认解冻科目「${label}」？`;
        return `确认删除科目「${label}」？`;
    }

    function dangerDescription() {
        if (!dangerAction) return undefined;
        const label = subjectLabel(dangerAction.node);
        if (dangerAction.type === 'freeze') return `将对科目「${label}」执行冻结`;
        if (dangerAction.type === 'unfreeze') return `将对科目「${label}」执行解冻`;
        return `将对科目「${label}」执行删除`;
    }

    function dangerImpact() {
        if (!dangerAction) return null;
        if (dangerAction.type === 'freeze') {
            return '冻结后科目内容不可变（不可编辑），需解冻后才能修改或删除；冻结状态不会被生产执行批次引用。';
        }
        if (dangerAction.type === 'unfreeze') {
            return '解冻后科目恢复为草稿（DRAFT），可继续编辑。';
        }
        const childCount = dangerAction.node.children?.length ?? 0;
        if (childCount > 0) {
            return `该科目存在 ${childCount} 个直接下级科目，删除将被拒绝；请先删除或迁移子级科目。此外，被引用或冻结中的科目同样不可删除。`;
        }
        return '将物理删除该科目。若该科目已被其他配置引用，删除将被拒绝；冻结中的科目需先解冻。';
    }

    function closeForm() {
        setFormOpen(false);
        setEditing(null);
        setActionError(null);
        subjectForm.resetFields();
    }

    function openCreate() {
        setEditing(null);
        setActionError(null);
        setFormOpen(true);
    }

    function openEdit(node: SubjectTreeNode) {
        setEditing(node);
        setActionError(null);
        setFormOpen(true);
    }

    function openImport() {
        setImportResult(null);
        setImportFileList([]);
        setActionError(null);
        setImportOpen(true);
    }

    const handleSubmit = (values: SubjectFormValues) => {
        if (editing) {
            updateMutation.mutate({
                code: editing.code ?? values.code,
                name: values.name.trim(),
                nameEn: values.nameEn?.trim() || undefined,
                level: editing.level ?? values.level,
                attribute: editing.attribute ?? values.attribute,
                balanceDirection: editing.balanceDirection ?? values.balanceDirection,
                currency: values.currency,
                effectiveFrom: values.effectiveFrom.format('YYYY-MM-DD'),
                effectiveTo: values.effectiveTo ? values.effectiveTo.format('YYYY-MM-DD') : undefined,
                remark: values.remark?.trim() || undefined,
                rowVersion: editing.rowVersion ?? 0,
            });
        } else {
            createMutation.mutate({
                parentId: values.parentId ?? undefined,
                code: values.code.trim(),
                name: values.name.trim(),
                nameEn: values.nameEn?.trim() || undefined,
                level: values.level,
                attribute: values.attribute,
                balanceDirection: values.balanceDirection,
                currency: values.currency,
                effectiveFrom: values.effectiveFrom.format('YYYY-MM-DD'),
                effectiveTo: values.effectiveTo ? values.effectiveTo.format('YYYY-MM-DD') : undefined,
                remark: values.remark?.trim() || undefined,
                requestId: generateRequestId(),
            });
        }
    };

    const handleImportChange: UploadProps['onChange'] = ({ fileList }) => {
        setImportFileList(fileList.slice(-1));
        const latest = fileList[fileList.length - 1];
        const file = latest?.originFileObj as File | undefined;
        if (file) {
            importMutation.mutate(file);
        }
    };

    const handleSearch = (values: FilterValues) => {
        const next = new URLSearchParams();
        const nextCode = values.code?.trim();
        const nextName = values.name?.trim();
        if (nextCode) next.set('code', nextCode);
        if (nextName) next.set('name', nextName);
        if (values.status) next.set('status', values.status);
        setSearchParams(next);
        setExpandedKeys(null);
    };

    // 重置口径（§8.3 D-R1，无期间配置页）：清空全部条件 + 自动查询——条件由 URL 驱动，
    // setSearchParams 置空即触发过滤重算（树表无分页/排序，页码归 1 不适用）
    const handleReset = () => {
        setSearchParams(new URLSearchParams());
        filterForm.setFieldsValue({ code: '', name: '', status: undefined });
        setExpandedKeys(null);
    };

    const handleExpand = (expanded: boolean, node: SubjectTreeNode) => {
        if (node.id == null) return;
        const next = new Set(visibleExpandedKeys);
        if (expanded) next.add(String(node.id));
        else next.delete(String(node.id));
        setExpandedKeys([...next]);
    };

    const allCollapsed = allExpandableKeys.length > 0 && visibleExpandedKeys.length === 0;
    const toggleExpandAll = () => {
        setExpandedKeys(allCollapsed ? allExpandableKeys : []);
    };

    const importColumns: TableProps<SubjectImportRow>['columns'] = [
        { title: '行号', dataIndex: 'line', key: 'line', width: 70 },
        {
            title: '结果',
            dataIndex: 'success',
            key: 'success',
            width: 80,
            render: (value: boolean | undefined) => (value ? '成功' : '失败'),
        },
        { title: '科目编码', dataIndex: 'code', key: 'code', width: 160, render: (value) => value ?? '—' },
        { title: '错误信息', dataIndex: 'message', key: 'message', render: (value) => value ?? '—' },
    ];

    const subjectColumns: TableProps<SubjectTreeNode>['columns'] = [
        {
            // 主标识列（§8.4）：编码胶囊 + 名称，名称带长文本截断 Tooltip 与编码一键复制
            title: '科目编码 / 名称',
            key: 'name',
            width: 580,
            render: (_, node) => (
                <span className="fmp4-subject-main">
                    {node.code ? <span className="fmp4-subject-code">{node.code}</span> : null}
                    <Typography.Text
                        className="fmp4-subject-name"
                        ellipsis={{ tooltip: true }}
                        copyable={node.code ? { text: node.code, tooltips: ['复制科目编码', '已复制'] } : false}
                        style={{ maxWidth: '100%' }}
                    >
                        {node.name ?? '未命名科目'}
                    </Typography.Text>
                </span>
            ),
        },
        {
            title: '状态',
            dataIndex: 'status',
            key: 'status',
            width: 120,
            align: 'center',
            render: (value: string | undefined) => <StatusTag status={value ?? ''} kind="subject" dot />,
        },
        {
            title: '操作',
            key: 'actions',
            width: 160,
            fixed: 'right',
            align: 'right',
            render: (_, node) => (
                <RowActions>
                    <RowAction tone="edit" onClick={() => openEdit(node)}>
                        编辑
                    </RowAction>
                    {node.status === 'DRAFT' && (
                        <RowAction tone="danger" onClick={() => requestFreeze(node)}>
                            冻结
                        </RowAction>
                    )}
                    {node.status === 'FROZEN' && (
                        <RowAction tone="danger" onClick={() => requestUnfreeze(node)}>
                            解冻
                        </RowAction>
                    )}
                    <Dropdown
                        trigger={['click']}
                        menu={{
                            items: [
                                {
                                    key: 'delete',
                                    label: '删除',
                                    danger: true,
                                    onClick: () => {
                                        setActionError(null);
                                        requestDelete(node);
                                    },
                                },
                            ],
                        }}
                    >
                        <Button
                            type="text"
                            size="small"
                            icon={<EllipsisOutlined aria-hidden />}
                            aria-label="更多操作"
                            className="fmp4-subject-more"
                        />
                    </Dropdown>
                </RowActions>
            ),
        },
    ];

    return (
        <PageShell
            className="fmp4-subject-page"
            title="科目管理"
            description="科目树维护：新增、修改说明、删除、冻结/解冻、初始化导入。"
            fill
            extra={
                // 主操作（§8.3）：次操作「导入」在左，实心主操作「新增科目」在右，全页唯一
                <Space>
                    <Button htmlType="button" icon={<UploadOutlined aria-hidden />} onClick={openImport}>
                        导入
                    </Button>
                    <Button type="primary" icon={<PlusOutlined aria-hidden />} onClick={openCreate}>
                        新增科目
                    </Button>
                </Space>
            }
        >
            {messageContextHolder}
            <div className="fmp4-subject-filter-bar">
                <Form<FilterValues>
                    form={filterForm}
                    layout="inline"
                    colon={false}
                    onFinish={handleSearch}
                    initialValues={{ code, name, status: status || undefined }}
                    className="fmp4-subject-filter-form"
                >
                    <Form.Item label="科目编码" name="code">
                        <Input
                            prefix={<SearchOutlined aria-hidden />}
                            placeholder="模糊查询，如 RB039"
                            allowClear
                            style={{ width: 200 }}
                        />
                    </Form.Item>
                    <Form.Item label="科目名称" name="name">
                        <Input
                            prefix={<SearchOutlined aria-hidden />}
                            placeholder="模糊查询，如 余额"
                            allowClear
                            style={{ width: 200 }}
                        />
                    </Form.Item>
                    <Form.Item label="状态" name="status">
                        <Select
                            allowClear
                            placeholder="全部状态"
                            options={SUBJECT_STATUS_OPTIONS}
                            style={{ width: 120 }}
                        />
                    </Form.Item>
                    <Form.Item className="fmp4-subject-filter-actions">
                        <Space>
                            <Button type="primary" htmlType="submit" loading={treeQuery.isFetching}>
                                查询
                            </Button>
                            <Button htmlType="button" onClick={handleReset} disabled={treeQuery.isFetching}>
                                重置
                            </Button>
                            <Button
                                htmlType="button"
                                onClick={toggleExpandAll}
                                disabled={allExpandableKeys.length === 0}
                            >
                                {allCollapsed ? '全部展开' : '全部折叠'}
                            </Button>
                        </Space>
                    </Form.Item>
                </Form>
            </div>
            <Panel>
                {treeQuery.isLoading ? (
                    <div style={{ display: 'flex', justifyContent: 'center', padding: 48 }}>
                        <Spin />
                    </div>
                ) : filteredTree.length === 0 ? (
                    // 空态两态（§8.6）：URL 存在任一筛选条件且结果空 → no-result；无条件且空 → no-data 引导新增
                    hasFilter ? (
                        <ListEmptyState type="no-result" onReset={handleReset} />
                    ) : (
                        <ListEmptyState type="no-data" actionLabel="新增科目" onAction={openCreate} />
                    )
                ) : (
                    <Table<SubjectTreeNode>
                        className="fmp4-subject-table"
                        rowKey={(node) => String(node.id ?? `${node.code ?? ''}-${node.name ?? ''}`)}
                        columns={subjectColumns}
                        dataSource={filteredTree}
                        loading={treeQuery.isFetching}
                        pagination={false}
                        virtual
                        scroll={{ x: 860, y: tableScrollY }}
                        expandable={{
                            expandedRowKeys: visibleExpandedKeys,
                            onExpand: (expanded, node) => handleExpand(expanded, node),
                            indentSize: 20,
                            expandIcon: ({ expanded, onExpand, record }) =>
                                (record.children?.length ?? 0) > 0 ? (
                                    <button
                                        type="button"
                                        className="fmp4-subject-expand"
                                        aria-label={expanded ? '折叠' : '展开'}
                                        aria-expanded={expanded}
                                        onClick={(event) => {
                                            event.stopPropagation();
                                            onExpand(record, event);
                                        }}
                                    >
                                        {expanded ? <DownOutlined aria-hidden /> : <RightOutlined aria-hidden />}
                                    </button>
                                ) : (
                                    <span className="fmp4-subject-expand is-leaf" aria-hidden="true">
                                        —
                                    </span>
                                ),
                        }}
                    />
                )}
            </Panel>

            <Modal
                title={editing ? '编辑科目' : '新增科目'}
                open={formOpen}
                onCancel={closeForm}
                onOk={() => subjectForm.submit()}
                confirmLoading={createMutation.isPending || updateMutation.isPending}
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
                <SubjectForm
                    form={subjectForm}
                    editing={editing}
                    treeSelectData={treeSelectData}
                    treeNodes={treeNodes}
                    onFinish={handleSubmit}
                />
            </Modal>

            <Modal
                title="初始化导入"
                open={importOpen}
                onCancel={() => {
                    setImportOpen(false);
                    setActionError(null);
                }}
                footer={null}
                destroyOnHidden
            >
                <Space direction="vertical" style={{ width: '100%' }} size="middle">
                    <Space>
                        <Button onClick={downloadSubjectTemplate}>下载模板</Button>
                        <Typography.Text type="secondary">先下载 CSV 模板，按列填写后上传</Typography.Text>
                    </Space>
                    <Upload
                        accept=".csv"
                        maxCount={1}
                        beforeUpload={() => false}
                        fileList={importFileList}
                        onChange={handleImportChange}
                    >
                        <Button loading={importMutation.isPending}>选择 CSV 文件</Button>
                    </Upload>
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
                    {importResult && (
                        <>
                            <Typography.Text>
                                {`共 ${importResult.total ?? 0} 行：成功 ${importResult.successCount ?? 0} 行，失败 ${importResult.failedCount ?? 0} 行`}
                            </Typography.Text>
                            <Table<SubjectImportRow>
                                rowKey={(row) => row.line ?? row.code ?? ''}
                                columns={importColumns}
                                dataSource={importResult.rows ?? []}
                                pagination={false}
                                size="small"
                                locale={{ emptyText: <Empty description="无导入明细" /> }}
                            />
                        </>
                    )}
                </Space>
            </Modal>

            <ConfirmDangerModal
                open={dangerAction !== null}
                title={dangerTitle()}
                description={dangerDescription()}
                impact={
                    <>
                        {dangerImpact()}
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
                confirmText={dangerAction?.type === 'delete' ? '确认删除' : '确认执行'}
                onCancel={() => {
                    setDangerAction(null);
                    setActionError(null);
                }}
                onConfirm={confirmDanger}
            />
        </PageShell>
    );
}

function SubjectForm({
    form,
    editing,
    treeSelectData,
    treeNodes,
    onFinish,
}: {
    form: ReturnType<typeof Form.useForm<SubjectFormValues>>[0];
    editing: SubjectTreeNode | null;
    treeSelectData: TreeSelectNode[];
    treeNodes: SubjectTreeNode[];
    onFinish: (values: SubjectFormValues) => void;
}) {
    const watchedParentId = Form.useWatch('parentId', form);
    const parentNode = watchedParentId != null ? findSubjectNode(treeNodes, watchedParentId) : null;

    const initialValues: Partial<SubjectFormValues> = editing
        ? {
              parentId: editing.parentId ?? null,
              code: editing.code,
              name: editing.name,
              nameEn: editing.nameEn ?? undefined,
              level: editing.level,
              attribute: editing.attribute,
              balanceDirection: editing.balanceDirection,
              currency: editing.currency,
              effectiveFrom: editing.effectiveFrom ? dayjs(editing.effectiveFrom) : undefined,
              effectiveTo: editing.effectiveTo ? dayjs(editing.effectiveTo) : null,
              remark: editing.remark ?? undefined,
          }
        : { level: 1, attribute: 'ASSET', balanceDirection: 'DEBIT', currency: 'CNY' };

    const handleValuesChange = (changed: Partial<SubjectFormValues>) => {
        if ('parentId' in changed && !editing) {
            const node = changed.parentId != null ? findSubjectNode(treeNodes, changed.parentId) : null;
            form.setFieldValue('level', node ? (node.level ?? 0) + 1 : 1);
        }
    };

    return (
        <Form<SubjectFormValues>
            form={form}
            layout="vertical"
            onFinish={onFinish}
            onValuesChange={handleValuesChange}
            initialValues={initialValues}
            style={{ marginTop: 16 }}
        >
            <Form.Item label="上级科目" name="parentId">
                <TreeSelect
                    treeData={treeSelectData}
                    allowClear
                    placeholder="不选表示一级科目"
                    disabled={editing !== null}
                    treeDefaultExpandAll
                />
            </Form.Item>
            <Form.Item
                label="科目编码"
                name="code"
                rules={[{ required: true, message: '请输入科目编码' }]}
                extra={
                    editing
                        ? '编码不可修改'
                        : parentNode
                          ? `本级段：最终编码 = ${parentNode.code ?? ''} + 本级段`
                          : '一级科目：本级段即完整编码'
                }
            >
                <Input placeholder="本级编码段，如 01" disabled={editing !== null} />
            </Form.Item>
            <Form.Item label="科目名称" name="name" rules={[{ required: true, message: '请输入科目名称' }]}>
                <Input placeholder="如 库存现金" />
            </Form.Item>
            <Form.Item label="英文名称" name="nameEn">
                <Input placeholder="如 Cash" />
            </Form.Item>
            <Form.Item label="科目级别" name="level" rules={[{ required: true, message: '请选择科目级别' }]}>
                <Select options={LEVEL_OPTIONS} disabled={editing !== null} />
            </Form.Item>
            <Form.Item label="科目类别" name="attribute" rules={[{ required: true, message: '请选择科目类别' }]}>
                <Select options={ATTRIBUTE_OPTIONS} disabled={editing !== null} />
            </Form.Item>
            <Form.Item
                label="余额方向"
                name="balanceDirection"
                rules={[{ required: true, message: '请选择余额方向' }]}
            >
                <Select options={BALANCE_DIRECTION_OPTIONS} disabled={editing !== null} />
            </Form.Item>
            <Form.Item label="币种" name="currency" rules={[{ required: true, message: '请选择币种' }]}>
                <Select options={CURRENCY_OPTIONS} />
            </Form.Item>
            <Form.Item
                label="生效日期"
                name="effectiveFrom"
                rules={[{ required: true, message: '请选择生效日期' }]}
            >
                <DatePicker format="YYYY-MM-DD" style={{ width: '100%' }} />
            </Form.Item>
            <Form.Item label="失效日期（不含当日，空表示长期有效）" name="effectiveTo">
                <DatePicker format="YYYY-MM-DD" style={{ width: '100%' }} />
            </Form.Item>
            <Form.Item label="说明" name="remark">
                <Input.TextArea rows={2} maxLength={512} />
            </Form.Item>
        </Form>
    );
}

export default SubjectListPage;
