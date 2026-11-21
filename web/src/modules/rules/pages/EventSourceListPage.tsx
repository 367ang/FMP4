import {
  Button,
  Card,
  DatePicker,
  Drawer,
  Empty,
  Form,
  Input,
  Radio,
  Select,
  Space,
  Table,
  Typography,
} from 'antd';
import type { TableProps } from 'antd';
import type { Dayjs } from 'dayjs';
import { useState } from 'react';
import { useSearchParams } from 'react-router-dom';

import ConditionTreeEditor from '@/components/ConditionTreeEditor';
import { createConditionTree } from '@/components/ConditionTreeEditor';
import type { ConditionGroupNode } from '@/components/ConditionTreeEditor';
import ServerPagination from '@/components/server-list/ServerPagination';
import { parsePagination } from '@/components/server-list/queryParams';

/**
 * 事件来源配置页（P4·01FE，概要设计 §4.1「会计引擎·事件来源」、§4.3 配置器、§5.4 条件与 SQL 安全）。
 *
 * 来源两模式（§5.4）：
 * - 模式一（目标表）：绑定 `v_tgt_<business>` 逻辑视图 + 单一可选筛选条件（空 = 全部记录）；
 * - 模式二（SQL 视图）：基准目标表 + 受限 SQL 关联其他目标表视图（须含基准表主键且与基准表行 1:1），
 *   账务基于视图行创建，状态/remark 回写仍回基准目标表。
 *
 * 骨架说明：布局与状态机按概要设计 §4.2/§4.3 先行落地；API 调用层（列表、目标元数据、
 * 字段解析、SQL 解析校验/EXPLAIN/样本预览、冻结/解冻）等 01BE 契约合并进 main 并经
 * `pnpm gen:api` 生成类型后接入，数据区暂以空态占位，不手写契约字段类型。
 */

/** 来源模式（骨架本地交互值；接入时以 01BE 契约枚举为准对齐） */
type SourceMode = 'TARGET_TABLE' | 'SQL_VIEW';

const MODE_OPTIONS: { value: SourceMode; label: string }[] = [
  { value: 'TARGET_TABLE', label: '目标表' },
  { value: 'SQL_VIEW', label: 'SQL 视图' },
];

interface HeadFormValues {
  code: string;
  name: string;
  effectiveRange?: [Dayjs | null, Dayjs | null] | null;
}

/** SQL 文本编辑区等宽字体（设计规范 §5） */
const SQL_EDITOR_STYLE: React.CSSProperties = {
  fontFamily: 'ui-monospace, "SF Mono", Menlo, monospace',
  fontSize: 12,
};

/** 字段解析展示区（§4.1「字段解析」）：契约接入后经字段解析端点加载，此处先占位 */
function FieldResolutionSection({ hint }: { hint: string }) {
  return (
    <Card size="small" title="字段解析">
      <Empty image={Empty.PRESENTED_IMAGE_SIMPLE} description={hint} />
    </Card>
  );
}

/**
 * SQL 校验与样本预览区：安全框架第 8 项——保存前解析校验 + EXPLAIN + 样本预览，
 * 均在后端只读事务中执行（§5.4 第 4 条）；契约接入后由「校验 SQL」「样本预览」动作填充。
 */
function SqlPreviewSection() {
  return (
    <Card size="small" title="SQL 校验与样本预览">
      <Empty
        image={Empty.PRESENTED_IMAGE_SIMPLE}
        description="保存前由后端执行解析校验、EXPLAIN 与样本预览（只读事务）；契约接入后启用"
      />
    </Card>
  );
}

/** 列骨架：render 与行类型随 01BE 契约生成后补齐（先契约后页面，不手写契约字段类型） */
const columns: TableProps<Record<string, unknown>>['columns'] = [
  { title: '编码', key: 'code', width: 220 },
  { title: '名称', key: 'name', width: 200 },
  { title: '来源模式', key: 'mode', width: 120 },
  { title: '基准目标表', key: 'baseTable', width: 160 },
  { title: '状态', key: 'status', width: 100 },
  { title: '有效期', key: 'period', width: 240 },
  // 操作列（编辑 / 冻结 / 解冻 / 版本历史）：冻结与解冻为危险动作，届时经 ConfirmDangerModal
  // 二次确认并展示影响范围（§4.2 第 4 条），随 01BE 契约接入实现。
  { title: '操作', key: 'actions', width: 260 },
];

function EventSourceListPage() {
  const [searchParams, setSearchParams] = useSearchParams();
  const codeLike = searchParams.get('code') ?? '';
  const nameLike = searchParams.get('name') ?? '';
  const { page, pageSize } = parsePagination(searchParams);

  const [editorOpen, setEditorOpen] = useState(false);
  const [sourceMode, setSourceMode] = useState<SourceMode>('TARGET_TABLE');
  const [tree, setTree] = useState<ConditionGroupNode>(() => createConditionTree('AND'));
  const [sqlText, setSqlText] = useState('');
  const [headForm] = Form.useForm<HeadFormValues>();

  /** 关闭抽屉并重置编辑状态，下次打开回到默认（目标表模式、空条件树） */
  const closeEditor = () => {
    setEditorOpen(false);
    setSourceMode('TARGET_TABLE');
    setTree(createConditionTree('AND'));
    setSqlText('');
    headForm.resetFields();
  };

  /** 查询条件进 URL search params（§4.4）：仅保留非空编码/名称 */
  const handleSearch = (values: { code?: string; name?: string }) => {
    const next = new URLSearchParams();
    const code = (values.code ?? '').trim();
    const name = (values.name ?? '').trim();
    if (code) next.set('code', code);
    if (name) next.set('name', name);
    setSearchParams(next);
  };

  /** 重置清空条件（§4.2 第 1 条） */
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

  return (
    <Card>
      <Typography.Title level={4} style={{ fontSize: 20, fontWeight: 600, marginBottom: 16 }}>
        事件来源配置
      </Typography.Title>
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
            <Button type="primary" htmlType="submit">
              查询
            </Button>
            <Button htmlType="button" onClick={handleReset}>
              重置
            </Button>
            <Button type="primary" ghost onClick={() => setEditorOpen(true)}>
              新建事件来源
            </Button>
          </Space>
        </Form.Item>
      </Form>
      <Table<Record<string, unknown>>
        size="small"
        rowKey="id"
        columns={columns}
        dataSource={[]}
        locale={{ emptyText: <Empty description="暂无事件来源" /> }}
        pagination={false}
      />
      <ServerPagination
        page={page}
        pageSize={pageSize}
        total={0}
        onChange={handlePageChange}
      />

      <Drawer
        title="事件来源编辑"
        open={editorOpen}
        onClose={closeEditor}
        width={880}
        destroyOnHidden
      >
        <Form<HeadFormValues>
          form={headForm}
          layout="inline"
          style={{ rowGap: 12, marginBottom: 16 }}
        >
          <Form.Item label="编码" name="code" rules={[{ required: true, message: '请输入事件来源编码' }]}>
            <Input placeholder="如 PAY_ORDER_SOURCE" style={{ width: 180 }} />
          </Form.Item>
          <Form.Item label="名称" name="name" rules={[{ required: true, message: '请输入事件来源名称' }]}>
            <Input placeholder="如 付款单事件来源" style={{ width: 180 }} />
          </Form.Item>
          <Form.Item label="有效期" name="effectiveRange">
            <DatePicker.RangePicker format="YYYY-MM-DD" allowEmpty={[false, true]} />
          </Form.Item>
        </Form>

        <Space direction="vertical" size={12} style={{ width: '100%' }}>
          <div>
            <Typography.Text type="secondary">来源模式：</Typography.Text>
            <Radio.Group
              data-testid="source-mode"
              optionType="button"
              buttonStyle="solid"
              value={sourceMode}
              options={MODE_OPTIONS}
              onChange={(e) => setSourceMode(e.target.value as SourceMode)}
            />
          </div>

          {sourceMode === 'TARGET_TABLE' ? (
            <>
              <div>
                <Typography.Text type="secondary">目标表逻辑视图（v_tgt_*）：</Typography.Text>
                <Select
                  data-testid="target-view-select"
                  options={[]}
                  placeholder="契约接入后从目标元数据加载"
                  style={{ minWidth: 240 }}
                  disabled
                />
              </div>
              <FieldResolutionSection hint="选择目标表视图后展示解析字段（字段 / 类型 / 说明）；契约接入后经字段解析端点加载" />
              <div>
                <Typography.Text type="secondary">
                  筛选条件（可选，空 = 该视图全部记录；逆向账务不经来源条件表达，由冲销事件承载）
                </Typography.Text>
                <ConditionTreeEditor fields={[]} value={tree} onChange={setTree} />
              </div>
            </>
          ) : (
            <>
              <div>
                <Typography.Text type="secondary">基准目标表：</Typography.Text>
                <Select
                  data-testid="base-table-select"
                  options={[]}
                  placeholder="契约接入后从目标元数据加载"
                  style={{ minWidth: 240 }}
                  disabled
                />
              </div>
              <div>
                <Typography.Text type="secondary">
                  受限 SQL（仅单条 SELECT；表白名单 = v_tgt_* 视图；参数仅绑定变量；须含基准表主键且与基准表行 1:1 不扇出）
                </Typography.Text>
                <Input.TextArea
                  data-testid="sql-text"
                  rows={6}
                  value={sqlText}
                  onChange={(e) => setSqlText(e.target.value)}
                  placeholder="SELECT a.*, b.xxx FROM v_tgt_pay_order a JOIN v_tgt_xxx b ON ..."
                  style={{ ...SQL_EDITOR_STYLE, marginTop: 4 }}
                />
              </div>
              <FieldResolutionSection hint="SQL 校验通过后展示解析字段；契约接入后启用" />
              <SqlPreviewSection />
            </>
          )}

          <Space>
            <Button type="primary" disabled data-testid="editor-save">
              保存
            </Button>
            <Button onClick={closeEditor}>取消</Button>
            <Typography.Text type="secondary">
              保存 / 校验 / 预览动作待 01BE 契约接入后启用
            </Typography.Text>
          </Space>
        </Space>
      </Drawer>
    </Card>
  );
}

export default EventSourceListPage;
