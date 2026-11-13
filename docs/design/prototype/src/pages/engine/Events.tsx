import { useState } from 'react'
import { Copy, Plus } from 'lucide-react'
import { Badge, Btn, Card, Drawer, PageHeader, StatusBadge, usePager } from '@/components/ui'
import { useToast } from '@/components/ui/Toast'
import { accountingEvents } from '@/mock/data'

const SUB_EVENTS = [
  { code: 'PAY_SUCCESS', name: '支付成功', condition: "direction = 'PAY'", statusField: 'accounting_status', dateField: 'trans_date', bizField: 'biz_no' },
  { code: 'PAY_RECEIVE', name: '收款确认', condition: "direction = 'RECEIVE'", statusField: 'accounting_status', dateField: 'trans_date', bizField: 'biz_no' },
]

export default function Events() {
  const toast = useToast()
  const { data, pager } = usePager(accountingEvents)
  const [detail, setDetail] = useState<(typeof accountingEvents)[0] | null>(null)

  return (
    <div className="page">
      <PageHeader title="会计事件" desc="子事件定义入账字段与状态/日期/单据字段 · 未冻结事件不可被执行批次引用"
        actions={<Btn variant="primary" onClick={() => toast('info', '新建会计事件（原型演示）')}><Plus size={14} /> 新建事件</Btn>} />
      <Card>
        <div className="table-wrap">
          <table className="dt">
            <thead><tr><th>事件编码</th><th>名称</th><th>事件来源</th><th>版本</th><th>子事件数</th><th>日期字段</th><th>单据字段</th><th>状态</th><th>操作</th></tr></thead>
            <tbody>
              {data.map((e) => (
                <tr key={e.code} className="clickable" onClick={() => setDetail(e)}>
                  <td className="mono">{e.code}</td>
                  <td><span className="link">{e.name}</span></td>
                  <td className="mono">{e.source}</td>
                  <td><Badge tone="accent">{e.version}</Badge></td>
                  <td className="num">{e.subEvents}</td>
                  <td className="mono">{e.dateField}</td>
                  <td className="mono">{e.bizField}</td>
                  <td><StatusBadge value={e.status} /></td>
                  <td onClick={(e2) => e2.stopPropagation()}>
                    {e.status === 'FROZEN'
                      ? <span className="link" onClick={() => toast('info', '「解冻」将复制为新草稿版本，历史凭证快照不受影响')}><Copy size={12} style={{ verticalAlign: -2 }} /> 解冻复制</span>
                      : <span className="link" onClick={() => toast('ok', '完整性校验通过，事件已冻结（原型演示）')}>冻结</span>}
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
        {pager}
      </Card>

      <Drawer open={!!detail} onClose={() => setDetail(null)} wide title={detail ? `会计事件 · ${detail.code} ${detail.name}` : ''}>
        {detail && (
          <>
            <div className="dl" style={{ marginBottom: 8 }}>
              <dt>事件来源</dt><dd className="mono">{detail.source}（一对一）</dd>
              <dt>冻结版本</dt><dd>{detail.version} · 生成不可变发布快照 rule_release</dd>
            </div>
            <div className="section-title">子事件定义</div>
            <div className="table-wrap">
              <table className="dt">
                <thead><tr><th>子事件</th><th>名称</th><th>判定条件</th><th>状态字段</th><th>日期字段</th><th>单据字段</th></tr></thead>
                <tbody>
                  {(detail.code === 'EVT_PAY' ? SUB_EVENTS : SUB_EVENTS.slice(0, 1)).map((s) => (
                    <tr key={s.code}>
                      <td className="mono">{s.code}</td><td>{s.name}</td>
                      <td className="mono" style={{ fontSize: 12 }}>{s.condition}</td>
                      <td className="mono">{s.statusField}</td><td className="mono">{s.dateField}</td><td className="mono">{s.bizField}</td>
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>
          </>
        )}
      </Drawer>
    </div>
  )
}
