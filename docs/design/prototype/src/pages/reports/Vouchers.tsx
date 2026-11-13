import { useMemo, useState } from 'react'
import { Download } from 'lucide-react'
import { Amount, Badge, Btn, Card, ConfirmModal, Drawer, Input, PageHeader, Select, StatusBadge, usePager } from '@/components/ui'
import { useToast } from '@/components/ui/Toast'
import { voucherEntries, vouchers } from '@/mock/data'

export default function Vouchers() {
  const toast = useToast()
  const [kind, setKind] = useState('')
  const [review, setReview] = useState('')
  const [kw, setKw] = useState('')
  const [detail, setDetail] = useState<(typeof vouchers)[0] | null>(null)
  const [confirm, setConfirm] = useState<{ type: 'approve' | 'reject' | 'reverse'; row: (typeof vouchers)[0] } | null>(null)

  const rows = useMemo(
    () => vouchers.filter((v) => (!kind || v.kind === kind) && (!review || v.review === review) && (!kw || v.no.includes(kw) || v.summary.includes(kw))),
    [kind, review, kw],
  )
  const { data, pager, reset } = usePager(rows)

  const entries = detail ? (voucherEntries[detail.no] ?? [
    { line: 1, subject: '10020101 基本户-工商银行', summary: detail.summary, debit: detail.debit, credit: '' },
    { line: 2, subject: '60010101 线上商品销售收入', summary: detail.summary, debit: '', credit: detail.credit },
  ]) : []

  return (
    <div className="page">
      <PageHeader title="凭证分录" desc="系统凭证无需复核 · 手工凭证复核通过后才进入有效账表 · 红冲互链可追溯"
        actions={<Btn onClick={() => toast('ok', '已按当前查询条件提交导出任务，完成后可下载 .xlsx（原型演示）')}><Download size={14} /> 导出</Btn>} />
      <Card>
        <div className="filter-bar">
          <div className="filter-item"><label>会计日期</label><Input type="date" defaultValue="2026-11-01" /></div>
          <div className="filter-item"><label>&nbsp;</label><Input type="date" defaultValue="2026-11-12" /></div>
          <div className="filter-item"><label>凭证类型</label>
            <Select value={kind} onChange={(e) => { setKind(e.target.value); reset() }}>
              <option value="">全部</option><option>系统凭证</option><option>手工凭证</option>
            </Select>
          </div>
          <div className="filter-item"><label>复核状态</label>
            <Select value={review} onChange={(e) => { setReview(e.target.value); reset() }}>
              <option value="">全部</option><option value="PENDING">待复核</option><option value="APPROVED">复核通过</option><option value="REJECTED">已驳回</option><option value="NOT_REQUIRED">无需复核</option>
            </Select>
          </div>
          <div className="filter-item"><label>凭证号 / 摘要</label><Input value={kw} onChange={(e) => { setKw(e.target.value); reset() }} /></div>
          <div className="filter-actions"><Btn variant="ghost" onClick={() => { setKind(''); setReview(''); setKw(''); reset() }}>重置</Btn><Btn variant="primary">查询</Btn></div>
        </div>
        <div className="table-wrap">
          <table className="dt">
            <thead><tr><th>凭证号</th><th>会计日期</th><th>类型</th><th>摘要</th><th className="r">借方</th><th className="r">贷方</th><th>复核</th><th>生效</th><th>冲销</th><th style={{ width: 190 }}>操作</th></tr></thead>
            <tbody>
              {data.map((v) => (
                <tr key={v.no} className="clickable" onClick={() => setDetail(v)}>
                  <td className="mono link">{v.no}</td>
                  <td className="mono">{v.date}</td>
                  <td><Badge tone={v.kind === '系统凭证' ? 'blue' : 'accent'}>{v.isReversal ? '红冲凭证' : v.kind}</Badge></td>
                  <td style={{ whiteSpace: 'normal', maxWidth: 240, fontSize: 12 }}>{v.summary}</td>
                  <td className="r"><Amount value={v.debit} /></td>
                  <td className="r"><Amount value={v.credit} /></td>
                  <td><StatusBadge value={v.review} /></td>
                  <td><StatusBadge value={v.effective} /></td>
                  <td>{v.reversal === 'REVERSED' ? <span className="link mono" style={{ fontSize: 12 }}>{v.reversedBy}</span> : v.reversalOf ? <span className="link mono" style={{ fontSize: 12 }}>原：{v.reversalOf}</span> : '—'}</td>
                  <td onClick={(e) => e.stopPropagation()}>
                    {v.review === 'PENDING' && <><span className="link" onClick={() => setConfirm({ type: 'approve', row: v })}>通过</span>{' · '}<span className="link" onClick={() => setConfirm({ type: 'reject', row: v })}>驳回</span>{' · '}</>}
                    {!v.isReversal && v.effective === 'EFFECTIVE' && v.reversal !== 'REVERSED' && (
                      <span className="link" style={{ color: 'var(--red)' }} onClick={() => setConfirm({ type: 'reverse', row: v })}>红冲</span>
                    )}
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
        {pager}
      </Card>

      <Drawer open={!!detail} onClose={() => setDetail(null)} wide title={detail ? `凭证 · ${detail.no}` : ''}>
        {detail && (
          <>
            <div className="dl" style={{ marginBottom: 12 }}>
              <dt>凭证类型</dt><dd>{detail.kind}{detail.isReversal ? '（红冲）' : ''}</dd>
              <dt>会计日期</dt><dd className="mono">{detail.date} · 期间 2026-11</dd>
              <dt>复核 / 生效</dt><dd><StatusBadge value={detail.review} /> <StatusBadge value={detail.effective} /></dd>
              {detail.target && <><dt>来源目标记录</dt><dd className="mono link">{detail.target}（可连续穿透原单与接口记录）</dd></>}
              {detail.reversalOf && <><dt>红冲关系</dt><dd>本凭证红冲 <span className="link mono">{detail.reversalOf}</span>（事实层负数，查询层可对向展示）</dd></>}
              {detail.reversedBy && <><dt>红冲关系</dt><dd>已被 <span className="link mono">{detail.reversedBy}</span> 红冲</dd></>}
            </div>
            <div className="section-title">分录明细</div>
            <table className="dt">
              <thead><tr><th>行</th><th>科目</th><th>摘要</th><th className="r">借方</th><th className="r">贷方</th></tr></thead>
              <tbody>
                {entries.map((e) => (
                  <tr key={e.line}>
                    <td className="num">{e.line}</td>
                    <td>{e.subject}</td>
                    <td style={{ fontSize: 12, whiteSpace: 'normal' }}>{e.summary}</td>
                    <td className="r">{e.debit ? <Amount value={e.debit} /> : ''}</td>
                    <td className="r">{e.credit ? <Amount value={e.credit} /> : ''}</td>
                  </tr>
                ))}
                <tr style={{ background: 'var(--surface-2)', fontWeight: 600 }}>
                  <td colSpan={3}>合计</td>
                  <td className="r"><Amount value={detail.debit} /></td>
                  <td className="r"><Amount value={detail.credit} /></td>
                </tr>
              </tbody>
            </table>
          </>
        )}
      </Drawer>

      <ConfirmModal open={!!confirm} danger={confirm?.type === 'reverse'} onClose={() => setConfirm(null)}
        title={confirm?.type === 'approve' ? '复核通过' : confirm?.type === 'reject' ? '复核驳回' : '红冲凭证'}
        confirmText={confirm?.type === 'reverse' ? '确认红冲' : '确认'}
        onConfirm={() => {
          if (confirm?.type === 'approve') toast('ok', `已复核通过 ${confirm.row.no}，同事务写入投影（仅应用一次）`)
          if (confirm?.type === 'reject') toast('ok', `已驳回 ${confirm.row.no}，可编辑后重新提交`)
          if (confirm?.type === 'reverse') toast('ok', `已生成红冲凭证（同一原凭证仅允许一张有效红冲）`)
          setConfirm(null)
        }}>
        {confirm?.type === 'approve' && `凭证「${confirm.row.no}」将由 PENDING+INACTIVE 改为 APPROVED+EFFECTIVE，并在同一事务内增加汇总与科目层投影。`}
        {confirm?.type === 'reject' && `凭证「${confirm.row.no}」将被驳回，仅改变复核状态，不产生任何投影。`}
        {confirm?.type === 'reverse' && `将对「${confirm.row.no}」生成红冲凭证：事实层保留原借贷方向、金额取相反数（-12,000.00），红冲日期作为新凭证会计日期；原凭证与本凭证互链。同期全额红冲后净额为 0。`}
      </ConfirmModal>
    </div>
  )
}
