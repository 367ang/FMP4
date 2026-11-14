import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import {
  Button,
  Card,
  DatePicker,
  Empty,
  Form,
  Input,
  Modal,
  Select,
  Space,
  Spin,
  Table,
  Tree,
  TreeSelect,
  Typography,
  Upload,
  message,
} from 'antd';
import type { TableProps, TreeDataNode, UploadFile, UploadProps } from 'antd';
import dayjs, { type Dayjs } from 'dayjs';
import { useMemo, useState } from 'react';
import { useSearchParams } from 'react-router-dom';

import { ApiError, httpClient } from '@/api/client';
import type { ErrorResponse } from '@/api/client';

/**
 * 科目树节点（与后端 SubjectTreeNode 契约一致）。
 * 说明：schema.d.ts 由 openapi-typescript 生成，本票未包含契约再生成；
 * 后端 /api/v1/subjects 端点上线后运行 scripts/gen-api.sh 即可替换为生成类型。
 */
interface SubjectTreeNode {
    id?: number;
    parentId?: number | null;
    code?: string;
    name?: string;
    nameEn?: string;
    level?: number;
    attribute?: string;
    balanceDirection?: string;
    currency?: string;
    status?: string;
    effectiveFrom?: string;
    effectiveTo?: string | null;
    remark?: string | null;
    rowVersion?: number;
    createdAt?: string;
    updatedAt?: string;
    children?: SubjectTreeNode[];
}

interface SubjectImportResult {
    total?: number;
    successCount?: number;
    failedCount?: number;
    rows?: SubjectImportRow[];
}

interface SubjectImportRow {
    line?: number;
    success?: boolean;
    code?: string | null;
    id?: number | null;
    message?: string | null;
}

/** 查询科目树（GET /api/v1/subjects/tree） */
function fetchSubjectTree(): Promise<SubjectTreeNode[]> {
    return httpClient.get<SubjectTreeNode[]>('/api/v1/subjects/tree');
}

interface SubjectCreatePayload {
    parentId?: number | null;
    code: string;
    name: string;
    nameEn?: string;
    level: number;
    attribute: string;
    balanceDirection: string;
    currency: string;
    effectiveFrom: string;
    effectiveTo?: string;
    remark?: string;
}

interface SubjectUpdatePayload {
    code: string;
    name: string;
    nameEn?: string;
    level: number;
    attribute: string;
    balanceDirection: string;
    currency: string;
    status: string;
    effectiveFrom: string;
    effectiveTo?: string;
    remark?: string;
    rowVersion: number;
}

function createSubject(payload: SubjectCreatePayload): Promise<SubjectTreeNode> {
    return httpClient.post<SubjectTreeNode>('/api/v1/subjects', { body: payload });
}

function updateSubject(id: number, payload: SubjectUpdatePayload): Promise<SubjectTreeNode> {
    return httpClient.put<SubjectTreeNode>(`/api/v1/subjects/${id}`, { body: payload });
}

/** 批量导入：multipart/form-data（httpClient 仅支持 JSON，这里用原生 fetch 组装 FormData） */
async function importSubjects(file: File): Promise<SubjectImportResult> {
    const base = import.meta.env.VITE_API_BASE_URL ?? '';
    const url = new URL(base + '/api/v1/subjects/import', window.location.origin).toString();
    const formData = new FormData();
    formData.append('file', file);
    const response = await fetch(url, { method: 'POST', body: formData, credentials: 'same-origin' });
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

const STATUS_OPTIONS = [
    { value: 'DRAFT', label: '草稿（DRAFT）' },
    { value: 'FROZEN', label: '已冻结（FROZEN）' },
    { value: 'DISABLED', label: '已停用（DISABLED）' },
];

const LEVEL_OPTIONS = [
    { value: 1, label: '一级' },
    { value: 2, label: '二级' },
    { value: 3, label: '三级' },
];

interface FilterValues {
    code?: string;
    name?: string;
}

/** 空树常量：稳定引用，避免 useMemo 依赖在每次渲染时变化 */
const EMPTY_TREE: SubjectTreeNode[] = [];

function matches(node: SubjectTreeNode, code: string, name: string): boolean {
    const codeHit = !code || (node.code ?? '').toLowerCase().includes(code.toLowerCase());
    const nameHit = !name || (node.name ?? '').toLowerCase().includes(name.toLowerCase());
    return codeHit && nameHit;
}

/** 按编码/名称过滤科目树；命中子节点时保留其祖先链路 */
function filterTree(nodes: SubjectTreeNode[], code: string, name: string): SubjectTreeNode[] {
    if (!code && !name) {
        return nodes;
    }
    const result: SubjectTreeNode[] = [];
    for (const node of nodes) {
        const children = filterTree(node.children ?? [], code, name);
        if (matches(node, code, name) || children.length > 0) {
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

function toTreeData(nodes: SubjectTreeNode[], onEdit?: (node: SubjectTreeNode) => void): TreeDataNode[] {
    return nodes.map((node) => ({
        key: node.id ?? `${node.code ?? ''}-${node.name ?? ''}`,
        title: (
            <span>
                {`${node.code ?? ''} ${node.name ?? ''}`.trim() || '未命名科目'}
                {onEdit && (
                    <Button
                        type="link"
                        size="small"
                        style={{ paddingLeft: 8 }}
                        onClick={(event) => {
                            event.stopPropagation();
                            onEdit(node);
                        }}
                    >
                        编辑
                    </Button>
                )}
            </span>
        ),
        children: toTreeData(node.children ?? [], onEdit),
    }));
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
    status?: string;
    effectiveFrom: Dayjs;
    effectiveTo?: Dayjs | null;
    remark?: string;
}

function SubjectListPage() {
    const [searchParams, setSearchParams] = useSearchParams();
    const code = searchParams.get('code') ?? '';
    const name = searchParams.get('name') ?? '';

    const queryClient = useQueryClient();
    const [messageApi, messageContextHolder] = message.useMessage();
    const [formOpen, setFormOpen] = useState(false);
    const [editing, setEditing] = useState<SubjectTreeNode | null>(null);
    const [importOpen, setImportOpen] = useState(false);
    const [importFileList, setImportFileList] = useState<UploadFile[]>([]);
    const [importResult, setImportResult] = useState<SubjectImportResult | null>(null);
    const [subjectForm] = Form.useForm<SubjectFormValues>();

    const treeQuery = useQuery({
        queryKey: ['subjects', 'tree'],
        queryFn: fetchSubjectTree,
    });

    const treeNodes = treeQuery.data ?? EMPTY_TREE;
    const filteredTree = useMemo(
        () => filterTree(treeNodes, code, name),
        [treeNodes, code, name],
    );
    const treeData = useMemo(() => toTreeData(filteredTree, openEdit), [filteredTree]);
    const treeSelectData = useMemo(() => toTreeSelectData(treeNodes), [treeNodes]);

    const createMutation = useMutation({
        mutationFn: createSubject,
        onSuccess: () => {
            messageApi.success('科目已创建', 1);
            closeForm();
            queryClient.invalidateQueries({ queryKey: ['subjects', 'tree'] });
        },
        onError: (error: Error) => messageApi.error(error.message),
    });

    const updateMutation = useMutation({
        mutationFn: (payload: SubjectUpdatePayload) => updateSubject(editing?.id as number, payload),
        onSuccess: () => {
            messageApi.success('科目已更新', 1);
            closeForm();
            queryClient.invalidateQueries({ queryKey: ['subjects', 'tree'] });
        },
        onError: (error: Error) => messageApi.error(error.message),
    });

    const importMutation = useMutation({
        mutationFn: importSubjects,
        onSuccess: (result) => setImportResult(result),
        onError: (error: Error) => messageApi.error(error.message),
    });

    function closeForm() {
        setFormOpen(false);
        setEditing(null);
        subjectForm.resetFields();
    }

    function openCreate() {
        setEditing(null);
        setFormOpen(true);
    }

    function openEdit(node: SubjectTreeNode) {
        setEditing(node);
        setFormOpen(true);
    }

    function openImport() {
        setImportResult(null);
        setImportFileList([]);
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
                status: values.status ?? editing.status ?? 'DRAFT',
                effectiveFrom: values.effectiveFrom.format('YYYY-MM-DD'),
                effectiveTo: values.effectiveTo ? values.effectiveTo.format('YYYY-MM-DD') : undefined,
                remark: values.remark?.trim() || undefined,
                rowVersion: editing.rowVersion ?? 0,
            });
        } else {
            createMutation.mutate({
                parentId: values.parentId ?? null,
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
        setSearchParams(next);
    };

    const handleReset = () => {
        setSearchParams(new URLSearchParams());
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

    return (
        <Card>
            {messageContextHolder}
            <Typography.Title level={4}>科目管理</Typography.Title>
            <Form<FilterValues>
                layout="inline"
                onFinish={handleSearch}
                initialValues={{ code, name }}
                style={{ rowGap: 8, marginBottom: 16 }}
            >
                <Form.Item label="科目编码" name="code">
                    <Input placeholder="模糊查询" allowClear style={{ width: 180 }} />
                </Form.Item>
                <Form.Item label="科目名称" name="name">
                    <Input placeholder="模糊查询" allowClear style={{ width: 180 }} />
                </Form.Item>
                <Form.Item>
                    <Space>
                        <Button type="primary" htmlType="submit" loading={treeQuery.isFetching}>
                            查询
                        </Button>
                        <Button htmlType="button" onClick={handleReset} disabled={treeQuery.isFetching}>
                            重置
                        </Button>
                        <Button type="primary" ghost onClick={openCreate}>
                            新增科目
                        </Button>
                        <Button htmlType="button" onClick={openImport}>
                            导入
                        </Button>
                    </Space>
                </Form.Item>
            </Form>
            {treeQuery.isLoading ? (
                <div style={{ display: 'flex', justifyContent: 'center', padding: 48 }}>
                    <Spin />
                </div>
            ) : treeData.length === 0 ? (
                <Empty description="暂无科目" />
            ) : (
                <Tree treeData={treeData} defaultExpandAll showLine />
            )}

            <Modal
                title={editing ? '编辑科目' : '新增科目'}
                open={formOpen}
                onCancel={closeForm}
                onOk={() => subjectForm.submit()}
                confirmLoading={createMutation.isPending || updateMutation.isPending}
                destroyOnHidden
            >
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
                onCancel={() => setImportOpen(false)}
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
        </Card>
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
              nameEn: editing.nameEn,
              level: editing.level,
              attribute: editing.attribute,
              balanceDirection: editing.balanceDirection,
              currency: editing.currency,
              status: editing.status ?? 'DRAFT',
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
            {editing && (
                <Form.Item label="配置状态" name="status" rules={[{ required: true }]}>
                    <Select options={STATUS_OPTIONS} />
                </Form.Item>
            )}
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
