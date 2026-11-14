import { Button, Card, Empty, Form, Input, Space, Spin, Tree, Typography } from 'antd';
import type { TreeDataNode } from 'antd';
import { useQuery } from '@tanstack/react-query';
import { useMemo } from 'react';
import { useSearchParams } from 'react-router-dom';

import { httpClient } from '@/api/client';

/**
 * 科目树节点（与后端 SubjectTreeNode 契约一致）。
 * 说明：schema.d.ts 由 openapi-typescript 生成，本票未包含契约再生成；
 * 后端 /api/v1/subjects 上线后运行 scripts/gen-api.sh 即可替换为生成类型。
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

/** 查询科目树（GET /api/v1/subjects/tree） */
function fetchSubjectTree(): Promise<SubjectTreeNode[]> {
    return httpClient.get<SubjectTreeNode[]>('/api/v1/subjects/tree');
}

interface FilterValues {
    code?: string;
    name?: string;
}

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

function toTreeData(nodes: SubjectTreeNode[]): TreeDataNode[] {
    return nodes.map((node) => ({
        key: node.id ?? `${node.code ?? ''}-${node.name ?? ''}`,
        title: `${node.code ?? ''} ${node.name ?? ''}`.trim() || '未命名科目',
        children: toTreeData(node.children ?? []),
    }));
}

function SubjectListPage() {
    const [searchParams, setSearchParams] = useSearchParams();
    const code = searchParams.get('code') ?? '';
    const name = searchParams.get('name') ?? '';

    const treeQuery = useQuery({
        queryKey: ['subjects', 'tree'],
        queryFn: fetchSubjectTree,
    });

    const filteredTree = useMemo(
        () => filterTree(treeQuery.data ?? [], code, name),
        [treeQuery.data, code, name],
    );
    const treeData = useMemo(() => toTreeData(filteredTree), [filteredTree]);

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

    return (
        <Card>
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
        </Card>
    );
}

export default SubjectListPage;
