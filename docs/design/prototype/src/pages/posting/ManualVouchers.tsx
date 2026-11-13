import { useMemo, useState } from 'react'
import { Paperclip, Plus, Trash2 } from 'lucide-react'
import { Amount, Badge, Btn, Card, Drawer, Input, PageHeader, Select, StatusBadge, usePager } from '@/components/ui'
import { useToast } from '@/components/ui/Toast'
import { vouchers } from '@/mock/data'

type Line = { subject: string; summary: string; debit: string; credit: string }

export default function ManualVouchers() {
  const toast = useToast()
  const rows = useMemo(() => vouchers.filter((v) => v.kind === '手工凭证'), [])
  const { data, pager } = usePager(rows)
  const [editing, setEditing] = useState(false)
  const [lines, setLines] = useState<Line[]>([
    { subject: '66020101 办公用品采购', summary: '计提 11 月办公室租金', debit: '8500.00', credit: '' },
    { subject: '22020101 应付供应商-顺丰物流', summary: '计提 11 月办公室租金', debit: '', credit: '8500.00' },
  ])

  const sum = (key: 'debit' | 'credit') => lines.reduce((acc, l) => acc + (parseFloat(l[key]) || 0), 0)
  const balanced = sum('debit') === sum('credit') && sum('debit') > 0

  const setLine = (i: number, patch: Partial<Line>) => setLines((prev) => prev.map((l, idx) => (idx === i ? { ...l, ...patch } : l)))

  return (
    <div className="page">
      <PageHeader title="手工凭证" desc="动态表单 · 借贷不平衡拒绝保存 · 未复核不进入任何有效汇总与科目层"
        actions={<Btn variant="primary" onClick={() => setEditing(true)}><Plus size={14} /> 录入手工凭证</Btn>} />
      <Card>
        <div className="table-wrap">
          <table className="dt">
            <thead><tr><th>凭证号</th><th>会计日期</th><th>摘要</th><th className="r">借方合计</th><th className="r">贷方合计</th><th>复核状态</th><th>生效状态</th><th>操作</th></tr></thead>
            <tbody>
              {data.map((v) => (
                <tr key={v.no}>
                  <td className="mono link">{v.no}</td>
                  <td className="mono">{v.date}</td>
                  <td style={{ whiteSpace: 'normal', maxWidth: 260 }}>{v.summary}</td>
                  <td className="r"><Amount value={v.debit} /></td>
                  <td className="r"><Amount value={v.credit} /></td>
                  <td><StatusBadge value={v.review} /></td>
                  <td><StatusBadge value={v.effective} /></td>
                  <td>
                    {v.review === 'REJECTED' && <span className="link">编辑重提</span>}
                    {v.review === 'PENDING' && <span style={{ color: 'var(--text-3)' }}>待复核（在「凭证分录」操作）</span>}
                    {v.review === 'APPROVED' && <span style={{ color: 'var(--text-3)' }}>已生效，仅可红冲</span>}
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
        {pager}
      </Card>

      <Drawer open={editing} onClose={() => setEditing(false)} wide title="录入手工凭证"
        footer={<>
          <Btn><Paperclip size={13} /> 附件（2）</Btn>
          <Btn onClick={() => setEditing(false)}>取消</Btn>
          <Btn variant="primary" onClick={() => {
            if (!balanced) { toast('err', '账务不平，保存失败！'); return }
            toast('ok', '已保存 MAN-202611-000013（PENDING · 未生效，不进入汇总）')
            setEditing(false)
          }}>保存</Btn>
        </>}>
        <div className="form-grid" style={{ marginBottom: 16 }}>
          <div className="form-item"><label>会计日期<span className="req">*</span></label><Input type="date" defaultValue="2026-11-12" /></div>
          <div className="form-item"><label>凭证表<span className="req">*</span></label><Select><option>VT_MANUAL 手工凭证表</option></Select></div>
          <div className="form-item full"><label>摘要<span className="req">*</span></label><Input defaultValue="计提 11 月办公室租金" /></div>
        </div>

        <div className="section-title">分录行</div>
        <table className="dt">
          <thead><tr><th style={{ width: 40 }}>#</th><th>科目<span className="req" style={{ color: 'var(--red)' }}>*</span></th><th>摘要</th><th className="r" style={{ width: 150 }}>借方金额</th><th className="r" style={{ width: 150 }}>贷方金额</th><th style={{ width: 50 }}></th></tr></thead>
          <tbody>
            {lines.map((l, i) => (
              <tr key={i}>
                <td className="num">{i + 1}</td>
                <td>
                  <Select value={l.subject} onChange={(e) => setLine(i, { subject: e.target.value })} style={{ width: '100%' }}>
                    <option>66020101 办公用品采购</option>
                    <option>22020101 应付供应商-顺丰物流</option>
                    <option>10020101 基本户-工商银行</option>
                    <option>60010101 线上商品销售收入</option>
                  </Select>
                </td>
                <td><Input value={l.summary} onChange={(e) => setLine(i, { summary: e.target.value })} style={{ width: '100%' }} /></td>
                <td className="r"><Input className="num" style={{ textAlign: 'right', width: '100%' }} value={l.debit} placeholder="0.00" onChange={(e) => setLine(i, { debit: e.target.value })} /></td>
                <td className="r"><Input className="num" style={{ textAlign: 'right', width: '100%' }} value={l.credit} placeholder="0.00" onChange={(e) => setLine(i, { credit: e.target.value })} /></td>
                <td><Btn variant="ghost" size="sm" disabled={lines.length <= 2} onClick={() => setLines((p) => p.filter((_, idx) => idx !== i))}><Trash2 size={13} /></Btn></td>
              </tr>
            ))}
            <tr style={{ background: 'var(--surface-2)', fontWeight: 600 }}>
              <td colSpan={3}>合计</td>
              <td className="r"><Amount value={sum('debit')} /></td>
              <td className="r"><Amount value={sum('credit')} /></td>
              <td></td>
            </tr>
          </tbody>
        </table>
        <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', marginTop: 10 }}>
          <Btn size="sm" onClick={() => setLines((p) => [...p, { subject: '66020101 办公用品采购', summary: '', debit: '', credit: '' }])}><Plus size={13} /> 添加分录行</Btn>
          {balanced
            ? <Badge tone="green">借贷平衡</Badge>
            : <Badge tone="red">借贷不平 · 差额 {Math.abs(sum('debit') - sum('credit')).toFixed(2)}</Badge>}
        </div>
      </Drawer>
    </div>
  )
}
