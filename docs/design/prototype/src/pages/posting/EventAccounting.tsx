import { useMemo, useState } from 'react'
import { PlayCircle } from 'lucide-react'
import { Amount, Badge, Btn, Card, ConfirmModal, Drawer, Input, PageHeader, Select, StatusBadge, Tabs, usePager } from '@/components/ui'
import { useToast } from '@/components/ui/Toast'
import { accountingBatches, targetRecords } from '@/mock/data'

export default function EventAccounting() {
  const toast = useToast()
  const [tab, setTab] = useState('records')
  const [status, setStatus] = useState('')
  const [kw, setKw] = useState('')
  const [detail, setDetail] = useState<(typeof targetRecords)[0] | null>(null)
  const [confirm, setConfirm] = useState<{ type: 'create' | 'errRollback' | 'finRollback'; row?: (typeof targetRecords)[0] } | null>(null)

  const rows = useMemo(
    () => targetRecords.filter((r) => (!status || r.status === status) && (!kw || r.bizNo.includes(kw))),
    [status, kw],
  )
  const { data, pager, reset } = usePager(rows)
  const { data: batchRows, pager: batchPager } = usePager(accountingBatches, 6)

  const doAction = () => {
    if (!confirm) return
    if (confirm.type === 'create') toast('ok', '已提交账务创建批次 AB-20261112-09（202 Accepted），正在后台执行')
    if (confirm.type === 'errRollback') toast('ok', `已将 ${confirm.row?.id} 错误数据回滚至 NEW，保留处理历史`)
    if (confirm.type === 'finRollback') toast('ok', `已提交财务回滚：按原凭证投影反向冲减 ${confirm.row?.voucher}`)
    setConfirm(null)
  }

  return (
    <div className="page">
      <PageHeader title="事件账务" desc="目标记录全生命周期：创建 / 错误回滚 / 财务回滚 · 穿透凭证与原单"
        actions={<Btn variant="accent" onClick={() => setConfirm({ type: 'create' })}><PlayCircle size={14} /> 创建账务</Btn>} />
      <Tabs items={[{ key: 'records', label: '目标记录' }, { key: 'batches', label: '执行批次' }]} active={tab} onChange={setTab} />

      {tab === 'records' ? (
        <Card>
          <div className="filter-bar">
            <div className="filter-item"><label>会计日期</label><Input type="date" defaultValue="2026-11-01" /><span style={{ fontSize: 12, color: 'var(--text-3)' }}>至</span></div>
            <div className="filter-item"><label>&nbsp;</label><Input type="date" defaultValue="2026-11-12" /></div>
            <div className="filter-item"><label>入账状态</label>
              <Select value={status} onChange={(e) => { setStatus(e.target.value); reset() }}>
                <option value="">全部</option>
                <option value="NEW">待生成</option><option value="GENERATED">已生成</option>
                <option value="GENERATED_ERROR">生成失败</option><option value="REV_GENERATED">已红冲</option><option value="NO_POSTING">无需建账</option>
              </Select>
            </div>
            <div className="filter-item"><label>业务单据号</label><Input value={kw} onChange={(e) => { setKw(e.target.value); reset() }} placeholder="单据号" /></div>
            <div className="filter-actions"><Btn variant="ghost" onClick={() => { setStatus(''); setKw(''); reset() }}>重置</Btn><Btn variant="primary">查询</Btn></div>
          </div>
          <div className="table-wrap">
            <table className="dt">
              <thead><tr><th>目标记录</th><th>业务单据号</th><th>类型</th><th>会计日期</th><th className="r">金额</th><th>入账状态</th><th>凭证号</th><th>执行批次</th><th style={{ width: 200 }}>操作</th></tr></thead>
              <tbody>
                {data.map((r) => (
                  <tr key={r.id} className="clickable" onClick={() => setDetail(r)}>
                    <td className="mono link">{r.id}</td>
                    <td className="mono">{r.bizNo}</td>
                    <td>{r.type}</td>
                    <td className="mono">{r.date}</td>
                    <td className="r">{r.amount ? <Amount value={r.amount} /> : <span style={{ color: 'var(--red)' }}>—</span>}</td>
                    <td><StatusBadge value={r.status} /></td>
                    <td className="mono" style={{ fontSize: 12 }}>{r.voucher || '—'}</td>
                    <td className="mono" style={{ fontSize: 12 }}>{r.batch || '—'}</td>
                    <td onClick={(e) => e.stopPropagation()}>
                      {r.status === 'NEW' && <span className="link" onClick={() => setConfirm({ type: 'create' })}>创建</span>}
                      {r.status === 'GENERATED_ERROR' && <span className="link" style={{ color: 'var(--red)' }} onClick={() => setConfirm({ type: 'errRollback', row: r })}>错误回滚</span>}
                      {r.status === 'GENERATED' && <span className="link" style={{ color: 'var(--red)' }} onClick={() => setConfirm({ type: 'finRollback', row: r })}>财务回滚</span>}
                      {r.voucher && <>{' · '}<span className="link">凭证</span></>}
                      {' · '}<span className="link">原单</span>
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
          {pager}
        </Card>
      ) : (
        <Card>
          <div className="table-wrap">
            <table className="dt">
              <thead><tr><th>批次号</th><th>会计事件</th><th>选数范围</th><th className="r">总数</th><th className="r">成功</th><th className="r">失败</th><th>发布快照</th><th>状态</th><th>启动时间</th></tr></thead>
              <tbody>
                {batchRows.map((b) => (
                  <tr key={b.id}>
                    <td className="mono link">{b.id}</td>
                    <td>{b.event}</td>
                    <td className="mono">{b.range}</td>
                    <td className="r num">{b.total.toLocaleString()}</td>
                    <td className="r"><span className="num" style={{ color: 'var(--green)' }}>{b.success.toLocaleString()}</span></td>
                    <td className="r">{b.failed > 0 ? <span className="num" style={{ color: 'var(--red)' }}>{b.failed}</span> : 0}</td>
                    <td className="mono" style={{ fontSize: 12 }}>{b.release}</td>
                    <td><StatusBadge value={b.status} /></td>
                    <td className="mono">{b.time}</td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
          {batchPager}
        </Card>
      )}

      <Drawer open={!!detail} onClose={() => setDetail(null)} title={detail ? `目标记录 · ${detail.id}` : ''}>
        {detail && (
          <>
            <div className="dl">
              <dt>业务单据号</dt><dd className="mono">{detail.bizNo}</dd>
              <dt>入账状态</dt><dd><StatusBadge value={detail.status} /></dd>
              <dt>会计日期</dt><dd className="mono">{detail.date}</dd>
              <dt>金额</dt><dd>{detail.amount ? <Amount value={detail.amount} /> : '—'}</dd>
              <dt>关联凭证</dt><dd className="mono">{detail.voucher ? <span className="link">{detail.voucher}</span> : '—'}</dd>
            </div>
            {detail.remark && (
              <>
                <div className="section-title">当前错误（remark）</div>
                <div style={{ fontSize: 13, color: 'var(--red)', background: 'var(--red-soft)', border: '1px solid var(--red-border)', borderRadius: 8, padding: 10 }}>{detail.remark}</div>
              </>
            )}
            <div className="section-title">处理历史（accounting_attempt）</div>
            <ul className="tl">
              <li><div className="tl-title">目标数据同步成功</div><div className="tl-time">2026-11-12 10:32:18 · 批次 IB20261112-0032</div></li>
              {detail.status !== 'NEW' && <li><div className="tl-title">账务创建{detail.status === 'GENERATED_ERROR' ? '失败' : '成功'}</div><div className="tl-time">{detail.batch} · 快照 REL-EVT_PAY-v5</div></li>}
              {detail.status === 'REV_GENERATED' && <li><div className="tl-title">红冲冲销</div><div className="tl-time">2026-11-12 · 红冲凭证 SYS-202611-000130</div></li>}
            </ul>
          </>
        )}
      </Drawer>

      <ConfirmModal open={!!confirm} danger={confirm?.type !== 'create'} onClose={() => setConfirm(null)} onConfirm={doAction}
        title={confirm?.type === 'create' ? '创建账务' : confirm?.type === 'errRollback' ? '错误数据回滚' : '财务数据回滚'}
        confirmText={confirm?.type === 'create' ? '提交批次' : '确认回滚'}>
        {confirm?.type === 'create' && '将对事件「EVT_PAY 支付业务事件」下 2026-11-12 的全部 NEW 记录发起创建（默认 5,000 条/批，记录级独立事务，失败不阻塞同批其他记录）。提交后返回批次号并轮询状态。'}
        {confirm?.type === 'errRollback' && `将目标记录「${confirm.row?.id}」由 GENERATED_ERROR 还原为 NEW，清理当前错误与批次字段，处理历史保留。`}
        {confirm?.type === 'finRollback' && `将「${confirm.row?.id}」的凭证 ${confirm.row?.voucher} 标记 ROLLED_BACK，并按原凭证投影反向冲减汇总与科目层（不按当前规则重算）。已红冲/已回滚数据不可执行本操作。`}
      </ConfirmModal>
    </div>
  )
}
