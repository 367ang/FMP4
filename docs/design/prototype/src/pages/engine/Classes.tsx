import { useState } from 'react'
import { Copy, Plus } from 'lucide-react'
import { Badge, Btn, Card, Drawer, PageHeader, StatusBadge, Tabs, usePager } from '@/components/ui'
import { useToast } from '@/components/ui/Toast'
import { accountingClasses, accountingRules } from '@/mock/data'

export default function Classes() {
  const toast = useToast()
  const { data, pager } = usePager(accountingClasses)
  const [detail, setDetail] = useState<(typeof accountingClasses)[0] | null>(null)
  const [tab, setTab] = useState('rules')

  return (
    <div className="page">
      <PageHeader title="会计分类与规则" desc="业务场景 → 明细分类 → 逐行分录取值 · 分类条件须能确定唯一分类（零/多命中记失败）"
        actions={<Btn variant="primary" onClick={() => toast('info', '新建会计分类（原型演示）')}><Plus size={14} /> 新建分类</Btn>} />
      <Card>
        <div className="table-wrap">
          <table className="dt">
            <thead><tr><th>分类编码</th><th>名称</th><th>所属事件</th><th>场景条件</th><th>绑定凭证表</th><th>分录行数</th><th>状态</th><th>操作</th></tr></thead>
            <tbody>
              {data.map((c) => (
                <tr key={c.code} className="clickable" onClick={() => setDetail(c)}>
                  <td className="mono">{c.code}</td>
                  <td><span className="link">{c.name}</span></td>
                  <td className="mono">{c.event}</td>
                  <td style={{ fontSize: 12 }}>{c.scenario}</td>
                  <td className="mono">{c.template}</td>
                  <td className="num">{c.rules}</td>
                  <td><StatusBadge value={c.status} /></td>
                  <td onClick={(e) => e.stopPropagation()}>
                    <span className="link"><Copy size={12} style={{ verticalAlign: -2 }} /> 复制</span>{' · '}<span className="link">停用</span>
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
        {pager}
      </Card>

      <Drawer open={!!detail} onClose={() => setDetail(null)} wide title={detail ? `会计分类 · ${detail.name}` : ''}>
        {detail && (
          <>
            <div className="dl" style={{ marginBottom: 12 }}>
              <dt>所属事件</dt><dd className="mono">{detail.event}</dd>
              <dt>场景条件</dt><dd><Badge tone="blue">{detail.scenario}</Badge>（引用条件组 FG_ONLINE）</dd>
              <dt>绑定凭证表</dt><dd className="mono">{detail.template}（绑定后不可变更）</dd>
            </div>
            <Tabs items={[{ key: 'rules', label: '分录规则（逐行）' }, { key: 'preview', label: '样本预览' }]} active={tab} onChange={setTab} />
            {tab === 'rules' ? (
              <div className="table-wrap">
                <table className="dt">
                  <thead><tr><th>行号</th><th>方向</th><th>科目取值</th><th>金额取值</th><th>摘要模板</th><th>状态</th></tr></thead>
                  <tbody>
                    {accountingRules.filter((r) => r.class === detail.code).map((r) => (
                      <tr key={r.id}>
                        <td className="num">{r.line}</td>
                        <td><Badge tone={r.direction === '借' ? 'blue' : 'accent'}>{r.direction}方</Badge></td>
                        <td>{r.subject}</td>
                        <td className="mono" style={{ fontSize: 12 }}>{r.amount}</td>
                        <td className="mono" style={{ fontSize: 12 }}>{r.summary}</td>
                        <td><StatusBadge value={r.status} /></td>
                      </tr>
                    ))}
                  </tbody>
                </table>
              </div>
            ) : (
              <div style={{ fontSize: 13, color: 'var(--text-2)', lineHeight: 2 }}>
                <div>样本记录：<span className="mono">PAY20261112001 · amount=1000.00 · channel=WECHAT</span></div>
                <div>命中分类：<Badge tone="green">CL_ONLINE 线上支付分类</Badge>（唯一命中）</div>
                <div>预览分录：</div>
                <div className="mono" style={{ background: 'var(--surface-2)', border: '1px solid var(--border)', borderRadius: 8, padding: 12, fontSize: 12 }}>
                  借：10020101 基本户-工商银行　1,000.00<br />
                  贷：60010101 线上商品销售收入　1,000.00
                </div>
                <div style={{ marginTop: 6, color: 'var(--green)' }}>✓ 借贷平衡 · 必输字段齐备 · 可冻结发布</div>
              </div>
            )}
          </>
        )}
      </Drawer>
    </div>
  )
}
