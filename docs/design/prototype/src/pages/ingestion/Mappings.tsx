import { useState } from 'react'
import { Plus } from 'lucide-react'
import { Badge, Btn, Card, Drawer, PageHeader, StatusBadge, usePager } from '@/components/ui'
import { useToast } from '@/components/ui/Toast'
import { mappings } from '@/mock/data'

const MAP_ITEMS = [
  { from: 'WECHAT', to: 'ONLINE 线上渠道', missing: '' },
  { from: 'ALIPAY', to: 'ONLINE 线上渠道', missing: '' },
  { from: 'UNIONPAY', to: 'OFFLINE 线下渠道', missing: '' },
  { from: 'CASH', to: 'OFFLINE 线下渠道', missing: '源值已停用' },
]

export default function Mappings() {
  const toast = useToast()
  const { data, pager } = usePager(mappings)
  const [detail, setDetail] = useState<(typeof mappings)[0] | null>(null)

  return (
    <div className="page">
      <PageHeader title="数据映射" desc="单字段 / 组合字段 / 值集映射 · 支持有效期与缺失处理预览"
        actions={<Btn variant="primary" onClick={() => toast('info', '新建映射（原型演示）')}><Plus size={14} /> 新建映射</Btn>} />
      <Card>
        <div className="table-wrap">
          <table className="dt">
            <thead><tr><th>编码</th><th>名称</th><th>类型</th><th>来源字段</th><th>目标</th><th>被引用</th><th>状态</th><th>操作</th></tr></thead>
            <tbody>
              {data.map((m) => (
                <tr key={m.code} className="clickable" onClick={() => setDetail(m)}>
                  <td className="mono">{m.code}</td>
                  <td><span className="link">{m.name}</span></td>
                  <td><Badge tone="accent">{m.kind}</Badge></td>
                  <td className="mono">{m.from}</td>
                  <td className="mono">{m.to}</td>
                  <td>{m.refs > 0 ? <Badge tone="blue">{m.refs} 处</Badge> : '—'}</td>
                  <td><StatusBadge value={m.status} /></td>
                  <td onClick={(e) => e.stopPropagation()}><span className="link">映射明细</span></td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
        {pager}
      </Card>

      <Drawer open={!!detail} onClose={() => setDetail(null)} title={detail ? `映射 · ${detail.name}` : ''}
        footer={<><Btn onClick={() => toast('info', '缺失处理预览：未命中值将按「验证失败」处理（原型演示）')}>缺失预览</Btn><Btn variant="primary" onClick={() => { toast('ok', '已保存（原型演示）'); setDetail(null) }}>保存</Btn></>}>
        {detail && (
          <>
            <div className="dl" style={{ marginBottom: 8 }}>
              <dt>映射类型</dt><dd>{detail.kind}</dd>
              <dt>生效区间</dt><dd className="mono">[2026-01-01, ∞)</dd>
            </div>
            <div className="table-wrap">
              <table className="dt">
                <thead><tr><th>来源值</th><th>目标值</th><th>提示</th></tr></thead>
                <tbody>
                  {MAP_ITEMS.map((it) => (
                    <tr key={it.from}>
                      <td className="mono">{it.from}</td><td>{it.to}</td>
                      <td>{it.missing ? <Badge tone="amber">{it.missing}</Badge> : '—'}</td>
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>
          </>
        )}
      </Drawer>
    </div>
  )
}
