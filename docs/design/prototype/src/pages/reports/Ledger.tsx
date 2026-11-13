import { useState } from 'react'
import { Download } from 'lucide-react'
import { Btn, Card, Drawer, Input, PageHeader, Select, usePager } from '@/components/ui'
import { useToast } from '@/components/ui/Toast'
import { ledgerRows } from '@/mock/data'

export default function Ledger() {
  const toast = useToast()
  const { data, pager } = usePager(ledgerRows, 10)
  const [drill, setDrill] = useState<string | null>(null)

  return (
    <div className="page">
      <PageHeader title="科目明细账" desc="三级科目为最小维度 · 一/二级仅汇总末级后代，不重复计算"
        actions={<Btn onClick={() => toast('ok', '已提交导出任务（原型演示）')}><Download size={14} /> 导出</Btn>} />
      <Card>
        <div className="filter-bar">
          <div className="filter-item"><label>科目</label>
            <Select defaultValue="10020101">
              <option value="10020101">10020101 基本户-工商银行</option>
              <option>10020102 基本户-招商银行</option>
              <option>60010101 线上商品销售收入</option>
            </Select>
          </div>
          <div className="filter-item"><label>会计期间</label><Input type="month" defaultValue="2026-11" /></div>
          <div className="filter-item"><label>币种</label><Select><option>CNY</option></Select></div>
          <div className="filter-actions"><Btn variant="ghost">重置</Btn><Btn variant="primary">查询</Btn></div>
        </div>
        <div className="table-wrap">
          <table className="dt">
            <thead><tr><th>日期</th><th>摘要</th><th>凭证号</th><th className="r">借方发生</th><th className="r">贷方发生</th><th>方向</th><th className="r">余额</th></tr></thead>
            <tbody>
              {data.map((r, i) => (
                <tr key={i} className={r.voucher ? 'clickable' : ''} onClick={() => r.voucher && setDrill(r.voucher)}>
                  <td className="mono">{r.date}</td>
                  <td style={{ whiteSpace: 'normal', maxWidth: 260, fontSize: 12, fontWeight: r.summary === '期初余额' ? 600 : 400 }}>{r.summary}</td>
                  <td className="mono" style={{ fontSize: 12 }}>{r.voucher ? <span className="link">{r.voucher}</span> : '—'}</td>
                  <td className="r num">{r.debit}</td>
                  <td className="r num" style={r.debit.startsWith('-') ? { color: 'var(--red)' } : undefined}>{r.credit}</td>
                  <td>{r.direction}</td>
                  <td className="r num">{r.balance}</td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
        {pager}
      </Card>

      <Drawer open={!!drill} onClose={() => setDrill(null)} title={`穿透明细 · ${drill ?? ''}`}>
        <div style={{ fontSize: 13, color: 'var(--text-2)', lineHeight: 2 }}>
          凭证 <span className="mono">{drill}</span> 的有效分录明细、来源目标记录与接口原单可在此连续穿透（原型演示）。
          <div style={{ marginTop: 8 }}><span className="link">前往「凭证分录」查看完整凭证 →</span></div>
        </div>
      </Drawer>
    </div>
  )
}
