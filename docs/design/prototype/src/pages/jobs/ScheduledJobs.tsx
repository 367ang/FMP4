import { useState } from 'react'
import { Play, Plus } from 'lucide-react'
import { Badge, Btn, Card, ConfirmModal, Drawer, PageHeader, StatusBadge, Tabs, usePager } from '@/components/ui'
import { useToast } from '@/components/ui/Toast'
import { jobRuns, scheduledJobs } from '@/mock/data'

export default function ScheduledJobs() {
  const toast = useToast()
  const [tab, setTab] = useState('jobs')
  const { data, pager } = usePager(scheduledJobs)
  const { data: runRows, pager: runPager } = usePager(jobRuns)
  const [confirm, setConfirm] = useState<{ job: (typeof scheduledJobs)[0]; action: string } | null>(null)
  const [log, setLog] = useState<(typeof jobRuns)[0] | null>(null)

  return (
    <div className="page">
      <PageHeader title="计划任务与运行日志" desc="同类型任务数据库互斥 · 异类型全局并发上限 3 · 超时中断可幂等重跑"
        actions={<Btn variant="primary" onClick={() => toast('info', '新建计划任务（原型演示）')}><Plus size={14} /> 新建任务</Btn>} />
      <Tabs items={[{ key: 'jobs', label: '计划任务' }, { key: 'runs', label: '运行日志' }]} active={tab} onChange={setTab} />

      {tab === 'jobs' ? (
        <Card>
          <div className="table-wrap">
            <table className="dt">
              <thead><tr><th>任务编码</th><th>名称</th><th>类型</th><th>Cron</th><th>状态</th><th>上次执行</th><th>结果</th><th style={{ width: 180 }}>操作</th></tr></thead>
              <tbody>
                {data.map((j) => (
                  <tr key={j.code}>
                    <td className="mono">{j.code}</td>
                    <td>{j.name}</td>
                    <td><Badge tone="blue">{j.type}</Badge></td>
                    <td className="mono" style={{ fontSize: 12 }}>{j.cron}</td>
                    <td><StatusBadge value={j.status} /></td>
                    <td className="mono" style={{ fontSize: 12 }}>{j.lastRun}</td>
                    <td><StatusBadge value={j.lastStatus} /></td>
                    <td>
                      <span className="link" onClick={() => setConfirm({ job: j, action: 'run' })}><Play size={11} style={{ verticalAlign: -1 }} /> 立即执行</span>{' · '}
                      <span className="link" onClick={() => setConfirm({ job: j, action: j.status === 'ENABLED' ? 'stop' : 'start' })}>{j.status === 'ENABLED' ? '停用' : '启用'}</span>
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
              <thead><tr><th>运行实例</th><th>任务</th><th>开始时间</th><th>耗时</th><th>状态</th><th>说明</th><th>操作</th></tr></thead>
              <tbody>
                {runRows.map((r) => (
                  <tr key={r.id} className="clickable" onClick={() => setLog(r)}>
                    <td className="mono link">{r.id}</td>
                    <td className="mono">{r.job}</td>
                    <td className="mono">{r.start}</td>
                    <td className="mono">{r.duration}</td>
                    <td><StatusBadge value={r.status} /></td>
                    <td style={{ fontSize: 12, whiteSpace: 'normal', maxWidth: 280 }}>{r.note}</td>
                    <td onClick={(e) => e.stopPropagation()}>
                      {r.status === 'FAILED' && <span className="link" onClick={() => toast('ok', `已重跑 ${r.id}：依赖记录幂等，不重复入账（原型演示）`)}>失败重跑</span>}
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
          {runPager}
        </Card>
      )}

      <Drawer open={!!log} onClose={() => setLog(null)} title={log ? `运行日志 · ${log.id}` : ''}>
        {log && (
          <>
            <div className="dl" style={{ marginBottom: 12 }}>
              <dt>任务</dt><dd className="mono">{log.job}</dd>
              <dt>状态</dt><dd><StatusBadge value={log.status} /></dd>
              <dt>耗时</dt><dd className="mono">{log.duration}</dd>
            </div>
            <pre className="mono" style={{ background: '#101013', color: '#d4d4d8', borderRadius: 8, padding: 14, fontSize: 12, overflow: 'auto' }}>
{`[${log.start}] INFO  batch claimed (SKIP LOCKED)
[${log.start}] INFO  ${log.note}
[${log.start}] INFO  traceId=trc-8f3a21`}
            </pre>
          </>
        )}
      </Drawer>

      <ConfirmModal open={!!confirm} onClose={() => setConfirm(null)}
        title={confirm?.action === 'run' ? '立即执行任务' : confirm?.action === 'stop' ? '停用任务' : '启用任务'}
        confirmText="确认"
        onConfirm={() => {
          if (confirm?.action === 'run') toast('ok', `已触发 ${confirm.job.code}；同类型任务互斥，重复触发仅返回已有实例`)
          else toast('ok', '操作成功（原型演示）')
          setConfirm(null)
        }}>
        {confirm?.action === 'run'
          ? `将立即创建「${confirm?.job.name}」执行批次。相同事件与期间的生成任务不会并发重叠。`
          : `确认${confirm?.action === 'stop' ? '停用' : '启用'}「${confirm?.job.name}」？`}
      </ConfirmModal>
    </div>
  )
}
