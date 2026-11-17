import { useMutation, useQuery } from '@tanstack/react-query';
import { Alert, Button, Drawer, Empty, Form, Input, Space, Spin, Table, Tag, Typography } from 'antd';
import type { TableProps } from 'antd';
import { useEffect, useState } from 'react';

import { httpClient } from '@/api/client';

/** 预览支持的配置类型（与 rule_release.config_type 一致） */
export type PreviewConfigType = 'filter_group' | 'mapping_def';

/** 样本输入字段（字段名 + 用途说明） */
interface PreviewField {
  name: string;
  hint?: string;
}

/** 后端 FilterFieldMetaResponse 字段 */
interface FilterFieldMetaRow {
  id?: number;
  fieldName: string;
  fieldType?: string;
  description?: string | null;
}

/** 后端 MappingItemResponse 字段 */
interface MappingItemRow {
  id?: number;
  targetField?: string;
  valueMethod?: string;
  sourceField?: string;
  constantValue?: string;
  valueSetId?: number;
}

/** 逐条件预览明细（FilterConditionPreview） */
interface FilterConditionPreviewRow {
  path: string;
  fieldName: string;
  operator: string;
  value?: string | null;
  hit: boolean;
}

/** 映射预览错误明细（MappingPreviewError） */
interface MappingPreviewErrorRow {
  targetField: string;
  rule: string;
  message: string;
}

/** POST /api/v1/releases/preview 响应（按 configType 二选一） */
interface PreviewResponse {
  matched?: boolean | null;
  path?: string | null;
  details?: FilterConditionPreviewRow[] | null;
  targetFields?: Record<string, string | null> | null;
  errors?: MappingPreviewErrorRow[] | null;
}

interface SamplePreviewDrawerProps {
  configType: PreviewConfigType;
  /** 配置对象业务主键；未定义时不发起查询 */
  configId?: number;
  configLabel?: string;
  open: boolean;
  onClose: () => void;
}

function fetchFilterFields(): Promise<FilterFieldMetaRow[]> {
  return httpClient.get<FilterFieldMetaRow[]>('/api/v1/filter-fields');
}

function fetchMappingItems(mappingId: number): Promise<MappingItemRow[]> {
  return httpClient.get<MappingItemRow[]>(`/api/v1/mappings/${mappingId}/items`);
}

function preview(payload: {
  configType: PreviewConfigType;
  configId: number;
  sample: Record<string, string>;
}): Promise<PreviewResponse> {
  return httpClient.post<PreviewResponse>('/api/v1/releases/preview', { body: payload });
}

/** 由映射行派生样本输入字段：SOURCE/CONCAT 用 sourceField，VALUESET 用 sourceField（缺省 targetField） */
function deriveMappingFields(items: MappingItemRow[]): PreviewField[] {
  const fields: PreviewField[] = [];
  const seen = new Set<string>();
  for (const item of items) {
    const key =
      item.valueMethod === 'VALUESET' ? (item.sourceField ?? item.targetField) : item.sourceField;
    if (key && !seen.has(key)) {
      seen.add(key);
      fields.push({ name: key });
    }
  }
  return fields;
}

/** 目标字段计算值展示：null 表示缺失来源/值集未匹配（伴随 errors 明细） */
function targetValueText(value: string | null | undefined): string {
  return value ?? '—';
}

/**
 * 样本预览抽屉（规则域私有组件）：输入一行样本字段值，调用后端 /preview 解释配置；
 * filter_group 展示命中结果 + 逐条件明细，mapping_def 展示目标字段计算值与错误明细。
 */
function SamplePreviewDrawer({ configType, configId, configLabel, open, onClose }: SamplePreviewDrawerProps) {
  const [sample, setSample] = useState<Record<string, string>>({});
  const [result, setResult] = useState<PreviewResponse | null>(null);

  const filterFieldsQuery = useQuery({
    queryKey: ['filterFields'],
    queryFn: fetchFilterFields,
    enabled: open && configType === 'filter_group',
    staleTime: 5 * 60_000,
  });

  const mappingItemsQuery = useQuery({
    queryKey: ['mappingItems', configId],
    queryFn: () => fetchMappingItems(configId as number),
    enabled: open && configType === 'mapping_def' && configId !== undefined,
  });

  const fields: PreviewField[] =
    configType === 'filter_group'
      ? (filterFieldsQuery.data ?? []).map((field) => ({
          name: field.fieldName,
          hint: field.fieldType ? `${field.fieldType}${field.description ? ` · ${field.description}` : ''}` : field.description ?? undefined,
        }))
      : deriveMappingFields(mappingItemsQuery.data ?? []);

  const previewMutation = useMutation({
    mutationFn: preview,
    onSuccess: setResult,
  });

  // 切换配置线时清空样本与上次结果，避免展示上一条配置的预览
  useEffect(() => {
    setSample({});
    setResult(null);
  }, [configType, configId]);

  const handleRun = () => {
    if (configId === undefined) return;
    previewMutation.mutate({ configType, configId, sample });
  };

  const setFieldValue = (name: string, value: string) => {
    setSample((prev) => ({ ...prev, [name]: value }));
  };

  const detailColumns: TableProps<FilterConditionPreviewRow>['columns'] = [
    { title: '命中路径', dataIndex: 'path', key: 'path', ellipsis: true },
    { title: '字段', dataIndex: 'fieldName', key: 'fieldName', width: 120 },
    { title: '操作符', dataIndex: 'operator', key: 'operator', width: 100 },
    {
      title: '条件值',
      dataIndex: 'value',
      key: 'value',
      width: 160,
      render: (value: string | null | undefined) => value ?? '—',
    },
    {
      title: '命中',
      dataIndex: 'hit',
      key: 'hit',
      width: 80,
      // 未命中是预览信息而非错误，用中性灰（设计规范 §7 红线：红色只表达「需要关注」）
      render: (hit: boolean) => (hit ? <Tag color="success">命中</Tag> : <Tag color="default">未命中</Tag>),
    },
  ];

  const targetEntries = Object.entries(result?.targetFields ?? {});
  const targetColumns: TableProps<{ field: string; value: string | null }>['columns'] = [
    { title: '目标字段', dataIndex: 'field', key: 'field', width: 160 },
    { title: '计算值', dataIndex: 'value', key: 'value', render: (value: string | null) => targetValueText(value) },
  ];

  const loading = filterFieldsQuery.isLoading || mappingItemsQuery.isLoading;

  return (
    <Drawer
      title={configLabel ? `样本预览 · ${configLabel}` : '样本预览'}
      open={open}
      onClose={onClose}
      width={760}
    >
      <Spin spinning={loading}>
        <Typography.Paragraph type="secondary" style={{ marginBottom: 12 }}>
          输入一行样本字段值（十进制字符串 / yyyy-MM-dd 日期），预览在只读事务中执行，不写任何表。
        </Typography.Paragraph>
        <Form layout="vertical">
          {fields.length === 0 && !loading ? (
            <Empty description="暂无需要输入的样本字段" />
          ) : (
            fields.map((field) => (
              <Form.Item
                key={field.name}
                label={field.hint ? `${field.name}（${field.hint}）` : field.name}
                htmlFor={`sample-field-${field.name}`}
              >
                <Input
                  id={`sample-field-${field.name}`}
                  allowClear
                  placeholder={field.hint?.startsWith('DATE') ? '如 2026-01-15' : `如 ${field.name} 的样本值`}
                  value={sample[field.name] ?? ''}
                  onChange={(event) => setFieldValue(field.name, event.target.value)}
                />
              </Form.Item>
            ))
          )}
          <Space>
            <Button
              type="primary"
              onClick={handleRun}
              loading={previewMutation.isPending}
              disabled={configId === undefined || fields.length === 0}
            >
              执行预览
            </Button>
            <Button onClick={() => setResult(null)} disabled={previewMutation.isPending}>
              清空结果
            </Button>
          </Space>
        </Form>

        {previewMutation.isError && (
          <Alert
            type="error"
            showIcon
            style={{ marginTop: 16 }}
            message="预览失败"
            description={(previewMutation.error as Error).message}
          />
        )}

        {result && result.matched !== null && result.matched !== undefined && (
          <div style={{ marginTop: 16 }}>
            <Alert
              type={result.matched ? 'success' : 'warning'}
              showIcon
              message={result.matched ? '样本命中' : '样本未命中'}
              description={result.path || undefined}
            />
            <Table<FilterConditionPreviewRow>
              rowKey={(row) => row.path}
              columns={detailColumns}
              dataSource={result.details ?? []}
              pagination={false}
              size="small"
              style={{ marginTop: 12 }}
              locale={{ emptyText: <Empty description="无条件明细" /> }}
            />
          </div>
        )}

        {result && result.targetFields !== null && result.targetFields !== undefined && (
          <div style={{ marginTop: 16 }}>
            {(result.errors ?? []).length > 0 && (
              <Alert
                type="warning"
                showIcon
                style={{ marginBottom: 12 }}
                message="部分目标字段缺失来源或值集未匹配"
                description={
                  <ul style={{ margin: 0, paddingLeft: 20 }}>
                    {(result.errors ?? []).map((item, index) => (
                      <li key={index}>
                        {item.targetField}[{item.rule}]：{item.message}
                      </li>
                    ))}
                  </ul>
                }
              />
            )}
            <Table<{ field: string; value: string | null }>
              rowKey={(row) => row.field}
              columns={targetColumns}
              dataSource={targetEntries.map(([field, value]) => ({ field, value }))}
              pagination={false}
              size="small"
              locale={{ emptyText: <Empty description="暂无目标字段" /> }}
            />
          </div>
        )}
      </Spin>
    </Drawer>
  );
}

export default SamplePreviewDrawer;
