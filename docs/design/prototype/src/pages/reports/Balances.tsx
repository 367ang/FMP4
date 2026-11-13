import { useState } from 'react'
import { Download } from 'lucide-react'
import { Badge, Btn, Card, Drawer, Input, PageHeader, Select, usePager } from '@/components/ui'
import { useToast } from '@/components/ui/Toast'
import { balanceRows } from '@/mock/data'

export default function Balances() {
  const toast = useToast()
  const [level, setLevel] = useState('')
  const rows = balanceRows.filter((r) => !level || String(r.level) === level)
  const { data, pager, reset } = usePager(rows, 10)
  const [drill, setDrill] = useState<(typeof balanceRows)[0] | null>(null)

  return (
    <div className="page">
      <PageHeader title="科目余额表" desc="日 / 月余额同源于科目日发生表 · 净额 = 借方 − 贷方 · 一期不跨币种折算"
        actions={<Btn onClick={() => toast('ok', '已提交导出任务（原型演示）')}><Download size={14} /> 导出</Btn>} />
      <Card>
        <div className="filter-bar">
          <div className="filter-item"><label>口径</label><Select><option>月余额（2026-11）</option><option>日余额（2026-11-12）</option></Select></div>
          <div className="filter-item"><label>科目级别</label>
            <Select value={level} onChange={(e) => { setLevel(e.target.value); reset() }}>
              <option value="">全部级别</option><option value="1">一级</option><option value="2">二级</option><option value="3">三级</option>
            </Select>
          </div>
          <div className="filter-item"><label>币种</label><Select><option>CNY</option></Select></div>
          <div className="filter-actions"><Btn variant="ghost" onClick={() => { setLevel(''); reset() }}>重置</Btn><Btn variant="primary">查询</Btn></div>
        </div>
        <div className="table-wrap">
          <table className="dt">
            <thead><tr><th>科目编码</th><th>科目名称</th><th className="r">期初借方</th><th className="r">期初贷方</th><th className="r">本期借方</th><th className="r">本期贷方</th><th className="r">期末借方</th><th className="r">期末贷方</th></tr></thead>
            <tbody>
              {data.map((r) => (
                <tr key={r.code} className={r.level === 3 ? 'clickable' : ''} onClick={() => r.level === 3 && setDrill(r)}>
                  <td className="mono">{r.code}</td>
                  <td>
                    <span style={{ paddingLeft: (r.level - 1) * 16, fontWeight: r.level === 1 ? 600 : 400 }}>{r.name}</span>
                    {r.level === 3 && <Badge tone="accent" > 可穿透</Badge>}
                  </td>
                  <td className="r num">{r.openD}</td><td className="r num">{r.openC}</td>
                  <td className="r num">{r.debit}</td><td className="r num">{r.credit}</td>
                  <td className="r num">{r.closeD}</td><td className="r num">{r.closeC}</td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
        {pager}
      </Card>

      <Drawer open={!!drill} onClose={() => setDrill(null)} title={drill ? `三级穿透 · ${drill.code} ${drill.name}` : ''}>
        <div style={{ fontSize: 13, color: 'var(--text-2)', lineHeight: 2 }}>
          期末余额 = 期初净额 + 本期净变动（借 − 贷），由科目日发生表直接计算，日 / 月口径一致。
          <div style={{ marginTop: 8 }}><span className="link">前往「科目明细账」查看逐笔发生 →</span></div>
        </div>
      </Drawer>
    </div>
  )
}
