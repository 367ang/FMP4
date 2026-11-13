import { useMemo, useState } from 'react'
import { Download } from 'lucide-react'
import { Amount, Badge, Btn, Card, Drawer, Input, PageHeader, Select, StatCards, StatusBadge, usePager } from '@/components/ui'
import { useToast } from '@/components/ui/Toast'
import { reconRows } from '@/mock/data'

export default function Reconciliation() {
  const toast = useToast()
  const [diffType, setDiffType] = useState('')
  const [kw, setKw] = useState('')
  const rows = useMemo(
    () => reconRows.filter((r) => (!diffType || r.diffType === diffType) && (!kw || r.bizNo.includes(kw))),
    [diffType, kw],
  )
  const { data, pager, reset } = usePager(rows)
  const [detail, setDetail] = useState<(typeof reconRows)[0] | null>(null)

  const diffCount = reconRows.filter((r) => r.diffType !== '无差异').length

  return (
    <div className="page">
      <PageHeader title="业财对账" desc="目标记录为锚点：业务金额与正向凭证借/贷分别核对 · 红冲净额单独展示 · 差异双向穿透"
        actions={<Btn onClick={() => toast('ok', '已提交差异清单导出（原型演示）')}><Download size={14} /> 导出差异</Btn>} />
      <StatCards items={[
        { label: '核对记录数', value: <span className="num">{reconRows.length}</span>, sub: '2026-11-01 ~ 2026-11-12' },
        { label: '无差异', value: <span className="num" style={{ color: 'var(--green)' }}>{reconRows.length - diffCount}</span> },
        { label: '存在差异 / 未闭环', value: <span className="num" style={{ color: 'var(--red)' }}>{diffCount}</span>, sub: '缺少凭证 1 · 生成失败 1 · 未复核 1' },
        { label: '差异金额合计', value: <span className="num">66.80</span> },
      ]} />
      <Card>
        <div className="filter-bar">
          <div className="filter-item"><label>差异类型</label>
            <Select value={diffType} onChange={(e) => { setDiffType(e.target.value); reset() }}>
              <option value="">全部</option><option>无差异</option><option>缺少凭证</option><option>生成失败</option><option>未复核</option>
            </Select>
          </div>
          <div className="filter-item"><label>单据号</label><Input value={kw} onChange={(e) => { setKw(e.target.value); reset() }} /></div>
          <div className="filter-actions"><Btn variant="ghost" onClick={() => { setDiffType(''); setKw(''); reset() }}>重置</Btn><Btn variant="primary">查询</Btn></div>
        </div>
        <div className="table-wrap">
          <table className="dt">
            <thead><tr><th>业务单据号</th><th>会计日期</th><th>事件</th><th className="r">业务金额</th><th className="r">正向借方</th><th className="r">正向贷方</th><th className="r">发生差异</th><th className="r">净发生额</th><th>入账状态</th><th>差异类型</th></tr></thead>
            <tbody>
              {data.map((r) => (
                <tr key={r.bizNo} className="clickable" onClick={() => setDetail(r)}>
                  <td className="mono link">{r.bizNo}</td>
                  <td className="mono">{r.date}</td>
                  <td className="mono" style={{ fontSize: 12 }}>{r.event}</td>
                  <td className="r">{r.bizAmount ? <Amount value={r.bizAmount} /> : <span style={{ color: 'var(--red)' }}>—</span>}</td>
                  <td className="r"><Amount value={r.voucherDebit} /></td>
                  <td className="r"><Amount value={r.voucherCredit} /></td>
                  <td className="r">{r.diff ? <Amount value={r.diff} /> : '—'}</td>
                  <td className="r"><Amount value={r.net} /></td>
                  <td><StatusBadge value={r.status} /></td>
                  <td>{r.diffType === '无差异' ? <Badge tone="green">无差异</Badge> : <Badge tone="red">{r.diffType}</Badge>}</td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
        {pager}
      </Card>

      <Drawer open={!!detail} onClose={() => setDetail(null)} title={detail ? `差异定位 · ${detail.bizNo}` : ''}>
        {detail && (
          <>
            <div className="dl" style={{ marginBottom: 12 }}>
              <dt>核对口径</dt><dd>业务金额 分别与正向凭证借方、贷方合计比较（一借一贷差异为 0）</dd>
              <dt>净额口径</dt><dd>正向 + 全部红冲合并；同期全额红冲净额为 0，但发生核对仍为 0 差异</dd>
              <dt>关联凭证</dt><dd className="mono">{detail.voucher ? <span className="link">{detail.voucher}</span> : '—'}</dd>
            </div>
            <div className="section-title">双向穿透</div>
            <div style={{ display: 'flex', flexDirection: 'column', gap: 8, fontSize: 13 }}>
              <span className="link">→ 接口原始报文（接口层）</span>
              <span className="link">→ 目标记录（目标层）</span>
              {detail.voucher && <span className="link">→ 凭证与分录（账务明细层）</span>}
            </div>
          </>
        )}
      </Drawer>
    </div>
  )
}
