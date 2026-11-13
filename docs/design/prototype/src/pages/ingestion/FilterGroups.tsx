import { useState } from 'react'
import { Plus, Trash2 } from 'lucide-react'
import { Badge, Btn, Card, Drawer, PageHeader, Select, StatusBadge, usePager } from '@/components/ui'
import { useToast } from '@/components/ui/Toast'
import { filterGroups } from '@/mock/data'

function CondRow({ field, op, value }: { field: string; op: string; value: string }) {
  return (
    <div className="cond-row">
      <Select defaultValue={field} style={{ minWidth: 160 }}>
        <option value="channel">channel（支付渠道）</option>
        <option value="amount">amount（金额）</option>
        <option value="trans_date">trans_date（交易日期）</option>
        <option value="biz_type">biz_type（业务类型）</option>
      </Select>
      <Select defaultValue={op} style={{ minWidth: 120 }}>
        {['EQ', 'NE', 'GT', 'GE', 'LT', 'LE', 'BETWEEN', 'IN', 'LIKE', 'CONTAINS', 'IS_NULL', 'NOT_NULL'].map((o) => <option key={o}>{o}</option>)}
      </Select>
      <input className="input" defaultValue={value} style={{ flex: 1 }} />
      <Btn variant="ghost" size="sm"><Trash2 size={13} /></Btn>
    </div>
  )
}

export default function FilterGroups() {
  const toast = useToast()
  const { data, pager } = usePager(filterGroups)
  const [detail, setDetail] = useState<(typeof filterGroups)[0] | null>(null)

  return (
    <div className="page">
      <PageHeader title="条件组" desc="类型化 AND/OR 条件树 · 普通条件由后端解释结构化 AST，不支持任意 SQL"
        actions={<Btn variant="primary" onClick={() => setDetail({ code: 'FG_NEW', name: '新建条件组', nodes: '', refs: 0, status: 'DRAFT' })}><Plus size={14} /> 新建条件组</Btn>} />
      <Card>
        <div className="table-wrap">
          <table className="dt">
            <thead><tr><th>编码</th><th>名称</th><th>条件表达式</th><th>被引用</th><th>状态</th><th>操作</th></tr></thead>
            <tbody>
              {data.map((g) => (
                <tr key={g.code} className="clickable" onClick={() => setDetail(g)}>
                  <td className="mono">{g.code}</td>
                  <td><span className="link">{g.name}</span></td>
                  <td className="mono" style={{ fontSize: 12 }}>{g.nodes}</td>
                  <td>{g.refs > 0 ? <Badge tone="blue">{g.refs} 处</Badge> : '—'}</td>
                  <td><StatusBadge value={g.status} /></td>
                  <td onClick={(e) => e.stopPropagation()}><span className="link">引用查看</span></td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
        {pager}
      </Card>

      <Drawer open={!!detail} onClose={() => setDetail(null)} wide title={detail ? `条件组 · ${detail.name}` : ''}
        footer={<>
          <Btn onClick={() => toast('info', '已用样本记录调用 /validate 测试：命中 12 条（原型演示）')}>样本测试</Btn>
          <Btn onClick={() => setDetail(null)}>取消</Btn>
          <Btn variant="primary" onClick={() => { toast('ok', '已保存（原型演示）'); setDetail(null) }}>保存</Btn>
        </>}>
        {detail && (
          <>
            <div className="cond-node">
              <Select defaultValue="AND" style={{ width: 100 }}><option>AND</option><option>OR</option></Select>
              <div className="cond-children">
                <CondRow field="channel" op="EQ" value="ONLINE" />
                <CondRow field="amount" op="GT" value="0" />
                <div className="cond-node">
                  <Select defaultValue="OR" style={{ width: 100 }}><option>AND</option><option>OR</option></Select>
                  <div className="cond-children">
                    <CondRow field="biz_type" op="IN" value="GOODS, SERVICE" />
                    <CondRow field="trans_date" op="BETWEEN" value="2026-11-01 ~ 2026-11-30（含两端）" />
                  </div>
                </div>
              </div>
            </div>
            <div style={{ marginTop: 10, fontSize: 12, color: 'var(--text-3)' }}>
              字段仅可从元数据选择；BETWEEN 包含起止两端；空值仅由 IS_NULL / NOT_NULL 处理。
            </div>
          </>
        )}
      </Drawer>
    </div>
  )
}
