import { useState } from 'react'
import { Plus } from 'lucide-react'
import { Badge, Btn, Card, Drawer, PageHeader, StatusBadge, usePager } from '@/components/ui'
import { useToast } from '@/components/ui/Toast'
import { eventSources } from '@/mock/data'

export default function EventSources() {
  const toast = useToast()
  const { data, pager } = usePager(eventSources)
  const [detail, setDetail] = useState<(typeof eventSources)[0] | null>(null)

  return (
    <div className="page">
      <PageHeader title="事件来源" desc="定义会计事件的取数范围：目标表视图或受限只读 SQL · 与会计事件一对一"
        actions={<Btn variant="primary" onClick={() => toast('info', '新建事件来源（原型演示）')}><Plus size={14} /> 新建来源</Btn>} />
      <Card>
        <div className="table-wrap">
          <table className="dt">
            <thead><tr><th>编码</th><th>名称</th><th>来源类型</th><th>来源对象</th><th>关联事件</th><th>状态</th><th>操作</th></tr></thead>
            <tbody>
              {data.map((s) => (
                <tr key={s.code} className="clickable" onClick={() => setDetail(s)}>
                  <td className="mono">{s.code}</td>
                  <td><span className="link">{s.name}</span></td>
                  <td><Badge tone={s.kind === '受限SQL' ? 'amber' : 'blue'}>{s.kind}</Badge></td>
                  <td className="mono" style={{ fontSize: 12 }}>{s.target}</td>
                  <td className="num">{s.events}</td>
                  <td><StatusBadge value={s.status} /></td>
                  <td onClick={(e) => e.stopPropagation()}><span className="link">字段解析</span></td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
        {pager}
      </Card>

      <Drawer open={!!detail} onClose={() => setDetail(null)} wide title={detail ? `事件来源 · ${detail.name}` : ''}
        footer={<><Btn onClick={() => toast('info', '样本预览：近 7 日命中 3,420 条（原型演示）')}>样本预览</Btn><Btn variant="primary" onClick={() => { toast('ok', '已保存（原型演示）'); setDetail(null) }}>保存</Btn></>}>
        {detail && (
          <>
            <div className="dl" style={{ marginBottom: 8 }}>
              <dt>来源类型</dt><dd>{detail.kind}</dd>
              <dt>正向条件</dt><dd className="mono">accounting_status = 'NEW' AND trans_date = :bizDate</dd>
              <dt>逆向条件</dt><dd className="mono">无（一期不回扫历史）</dd>
            </div>
            {detail.kind === '受限SQL' ? (
              <>
                <div className="section-title">受限 SQL（只读白名单）</div>
                <pre className="mono" style={{ background: '#101013', color: '#d4d4d8', borderRadius: 8, padding: 14, fontSize: 12 }}>
{`SELECT bill_no, line_no, settle_date, amount, currency
FROM v_tgt_settle_bill
WHERE accounting_status = 'NEW'
  AND settle_date = :bizDate`}
                </pre>
                <div style={{ marginTop: 8, fontSize: 12, color: 'var(--amber)' }}>
                  约束：仅单条 SELECT；表白名单校验；绑定变量；语句超时 10s；保存前执行 EXPLAIN。
                </div>
              </>
            ) : (
              <>
                <div className="section-title">可选字段（来自逻辑视图元数据）</div>
                <div style={{ display: 'flex', flexWrap: 'wrap', gap: 6 }}>
                  {['biz_no', 'trans_date', 'amount', 'direction', 'channel', 'currency', 'payer', 'payee', 'accounting_status', 'accounting_date'].map((f) => (
                    <Badge key={f} tone="gray">{f}</Badge>
                  ))}
                </div>
              </>
            )}
          </>
        )}
      </Drawer>
    </div>
  )
}
