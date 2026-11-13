import { useState } from 'react'
import { PlayCircle } from 'lucide-react'
import { Badge, Btn, Card, Drawer, PageHeader, StatusBadge, usePager } from '@/components/ui'
import { useToast } from '@/components/ui/Toast'
import { closeChecks } from '@/mock/data'

export default function CloseCheck() {
  const toast = useToast()
  const { data, pager } = usePager(closeChecks)
  const [detail, setDetail] = useState<(typeof closeChecks)[0] | null>(null)

  return (
    <div className="page">
      <PageHeader title="关账检查" desc="按期间生成不可变检查快照 · 全部异常处理后重新检查方可标记通过 · 一期不锁定期间"
        actions={<Btn variant="accent" onClick={() => toast('ok', '已对 2026-11 期间发起关账检查（原型演示）')}><PlayCircle size={14} /> 执行检查</Btn>} />
      <Card>
        <div className="table-wrap">
          <table className="dt">
            <thead><tr><th>检查批次</th><th>会计期间</th><th>检查结论</th><th>异常项数</th><th>执行时间</th><th>操作</th></tr></thead>
            <tbody>
              {data.map((c) => (
                <tr key={c.id} className="clickable" onClick={() => setDetail(c)}>
                  <td className="mono link">{c.id}</td>
                  <td className="mono">{c.period}</td>
                  <td><StatusBadge value={c.status} /></td>
                  <td className="num">{c.items.length}</td>
                  <td className="mono">{c.time}</td>
                  <td onClick={(e) => e.stopPropagation()}><span className="link">异常清单</span>{' · '}<span className="link" onClick={() => toast('info', '已发起重新检查（原型演示）')}>重新检查</span></td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
        {pager}
      </Card>

      <Drawer open={!!detail} onClose={() => setDetail(null)} title={detail ? `检查快照 · ${detail.id}（${detail.period}）` : ''}>
        {detail && (
          <>
            {detail.status === 'HAS_EXCEPTION' ? (
              <div style={{ marginBottom: 14, padding: 12, borderRadius: 8, background: 'var(--red-soft)', border: '1px solid var(--red-border)', color: 'var(--red)', fontSize: 13 }}>
                存在未处理异常，期间账务尚未闭环。处理全部异常后需重新执行检查。
              </div>
            ) : (
              <div style={{ marginBottom: 14, padding: 12, borderRadius: 8, background: 'var(--green-soft)', border: '1px solid var(--green-border)', color: 'var(--green)', fontSize: 13 }}>
                检查通过：该期间在 {detail.time} 时点账务闭环（一期不自动锁定期间）。
              </div>
            )}
            {detail.items.length > 0 && (
              <div className="table-wrap">
                <table className="dt">
                  <thead><tr><th>异常类型</th><th className="r">数量</th><th>说明</th><th>穿透</th></tr></thead>
                  <tbody>
                    {detail.items.map((it, i) => (
                      <tr key={i}>
                        <td><Badge tone="red">{it.type}</Badge></td>
                        <td className="r num">{it.count}</td>
                        <td style={{ whiteSpace: 'normal', fontSize: 12 }}>{it.desc}</td>
                        <td><span className="link">前往「{it.link}」</span></td>
                      </tr>
                    ))}
                  </tbody>
                </table>
              </div>
            )}
          </>
        )}
      </Drawer>
    </div>
  )
}
