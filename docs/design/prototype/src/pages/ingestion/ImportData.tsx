import { useMemo, useState } from 'react'
import { Amount, Badge, Btn, Card, Drawer, Input, PageHeader, Select, StatusBadge, Tabs, usePager } from '@/components/ui'
import { ingestBatches, interfaceLines, targetRecords } from '@/mock/data'

export default function ImportData() {
  const [tab, setTab] = useState('lines')
  const [batch, setBatch] = useState('')
  const [status, setStatus] = useState('')
  const [kw, setKw] = useState('')
  const [payload, setPayload] = useState<(typeof interfaceLines)[0] | null>(null)

  const lines = useMemo(
    () => interfaceLines.filter((l) => (!batch || l.batch === batch) && (!status || l.status === status) && (!kw || l.bizNo.includes(kw))),
    [batch, status, kw],
  )
  const { data: batchRows, pager: batchPager } = usePager(ingestBatches, 6)
  const { data: lineRows, pager: linePager, reset } = usePager(lines)

  return (
    <div className="page">
      <PageHeader title="导入数据查看" desc="接口批次 → 原始报文行 → 目标记录 三级穿透 · 原始报文保留 12 个月" />
      <Tabs items={[{ key: 'lines', label: '报文行明细' }, { key: 'batches', label: '接入批次' }]} active={tab} onChange={setTab} />

      {tab === 'batches' ? (
        <Card>
          <div className="table-wrap">
            <table className="dt">
              <thead><tr><th>批次号</th><th>接口</th><th>来源</th><th>接收</th><th className="r">验证通过</th><th className="r">验证失败</th><th className="r">已同步目标层</th><th>状态</th><th>接入时间</th></tr></thead>
              <tbody>
                {batchRows.map((b) => (
                  <tr key={b.id} className="clickable" onClick={() => { setBatch(b.id); setTab('lines') }}>
                    <td className="mono link">{b.id}</td>
                    <td className="mono">{b.interfaceCode}</td><td>{b.source}</td>
                    <td className="num">{b.received}</td>
                    <td className="r"><span className="num" style={{ color: 'var(--green)' }}>{b.valid}</span></td>
                    <td className="r">{b.invalid > 0 ? <span className="num" style={{ color: 'var(--red)' }}>{b.invalid}</span> : 0}</td>
                    <td className="r num">{b.synced}</td>
                    <td><StatusBadge value={b.status} /></td>
                    <td className="mono">{b.time}</td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
          {batchPager}
        </Card>
      ) : (
        <Card>
          <div className="filter-bar">
            <div className="filter-item"><label>接入批次</label>
              <Select value={batch} onChange={(e) => { setBatch(e.target.value); reset() }}>
                <option value="">全部批次</option>
                {ingestBatches.map((b) => <option key={b.id} value={b.id}>{b.id}</option>)}
              </Select>
            </div>
            <div className="filter-item"><label>验证状态</label>
              <Select value={status} onChange={(e) => { setStatus(e.target.value); reset() }}>
                <option value="">全部</option><option value="VALID">验证通过</option><option value="INVALID">验证失败</option>
              </Select>
            </div>
            <div className="filter-item"><label>业务单据号</label><Input placeholder="如 PAY20261112001" value={kw} onChange={(e) => { setKw(e.target.value); reset() }} /></div>
            <div className="filter-actions"><Btn variant="ghost" onClick={() => { setBatch(''); setStatus(''); setKw(''); reset() }}>重置</Btn><Btn variant="primary">查询</Btn></div>
          </div>
          <div className="table-wrap">
            <table className="dt">
              <thead><tr><th>行号</th><th>业务单据号</th><th>批次</th><th className="r">金额</th><th>验证状态</th><th>错误信息</th><th>操作</th></tr></thead>
              <tbody>
                {lineRows.map((l) => {
                  const target = targetRecords.find((t) => t.bizNo === l.bizNo)
                  return (
                    <tr key={l.id} className="clickable" onClick={() => setPayload(l)}>
                      <td className="mono">{l.id}</td>
                      <td className="mono">{l.bizNo}</td>
                      <td className="mono" style={{ fontSize: 12 }}>{l.batch}</td>
                      <td className="r">{l.amount ? <Amount value={l.amount} /> : <span style={{ color: 'var(--red)' }}>空</span>}</td>
                      <td><StatusBadge value={l.status} /></td>
                      <td style={{ maxWidth: 260, whiteSpace: 'normal', color: l.error ? 'var(--red)' : 'var(--text-3)', fontSize: 12 }}>{l.error || '—'}</td>
                      <td onClick={(e) => e.stopPropagation()}>
                        <span className="link" onClick={() => setPayload(l)}>原始报文</span>
                        {target && <>{' · '}<span className="link" title="穿透目标记录">目标记录 {target.id}</span></>}
                      </td>
                    </tr>
                  )
                })}
              </tbody>
            </table>
          </div>
          {linePager}
        </Card>
      )}

      <Drawer open={!!payload} onClose={() => setPayload(null)} title={payload ? `原始报文 · ${payload.bizNo}` : ''}>
        {payload && (
          <>
            {payload.error && <div style={{ marginBottom: 12 }}><Badge tone="red">{payload.error}</Badge></div>}
            <pre className="mono" style={{ background: 'var(--surface-2)', border: '1px solid var(--border)', borderRadius: 8, padding: 14, fontSize: 12, overflow: 'auto' }}>
{JSON.stringify({
  sourceSystem: 'PAYMENT',
  bizNo: payload.bizNo,
  transDate: '2026-11-12',
  amount: payload.amount || null,
  direction: 'PAY',
  channel: 'WECHAT',
  currency: 'CNY',
  payer: '上海某某科技有限公司',
  payee: 'FMP4 自营商城',
}, null, 2)}
            </pre>
            <div className="section-title">血缘追溯</div>
            <ul className="tl">
              <li><div className="tl-title">接口层 · {payload.batch}</div><div className="tl-time">接收并验证 · {payload.status === 'VALID' ? '通过' : '失败'}</div></li>
              {payload.status === 'VALID' && (
                <li><div className="tl-title">目标层 · {targetRecords.find((t) => t.bizNo === payload.bizNo)?.id ?? '—'}</div><div className="tl-time">经数据规则 DR_PAY2TGT 同步</div></li>
              )}
              {targetRecords.find((t) => t.bizNo === payload.bizNo)?.voucher && (
                <li><div className="tl-title">账务明细层 · {targetRecords.find((t) => t.bizNo === payload.bizNo)?.voucher}</div><div className="tl-time">会计引擎生成</div></li>
              )}
            </ul>
          </>
        )}
      </Drawer>
    </div>
  )
}
