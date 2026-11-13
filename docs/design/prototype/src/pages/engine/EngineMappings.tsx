import { useState } from 'react'
import { Plus } from 'lucide-react'
import { Badge, Btn, Card, Drawer, PageHeader, StatusBadge, usePager } from '@/components/ui'
import { useToast } from '@/components/ui/Toast'

const rows = [
  { code: 'EM_CHANNEL_SUBJ', name: '渠道→借方科目', event: 'EVT_PAY', kind: '组合键', key: 'channel + direction', target: 'subject_code', status: 'FROZEN' },
  { code: 'EM_BIZ_SUMMARY', name: '摘要拼接映射', event: 'EVT_PAY', kind: '枚举映射', key: 'biz_type', target: 'summary_template', status: 'FROZEN' },
  { code: 'EM_REGION_DIM', name: '区域辅助维度', event: 'EVT_PAY', kind: '值集映射', key: 'region_code', target: 'attrs.region', status: 'DRAFT' },
]

export default function EngineMappings() {
  const toast = useToast()
  const { data, pager } = usePager(rows)
  const [detail, setDetail] = useState<(typeof rows)[0] | null>(null)

  return (
    <div className="page">
      <PageHeader title="映射维护" desc="会计事件字段级映射：组合键、枚举 / 值集映射 · 冻结后进入发布快照"
        actions={<Btn variant="primary" onClick={() => toast('info', '新建事件映射（原型演示）')}><Plus size={14} /> 新建映射</Btn>} />
      <Card>
        <div className="table-wrap">
          <table className="dt">
            <thead><tr><th>编码</th><th>名称</th><th>所属事件</th><th>类型</th><th>组合键</th><th>目标字段</th><th>状态</th></tr></thead>
            <tbody>
              {data.map((m) => (
                <tr key={m.code} className="clickable" onClick={() => setDetail(m)}>
                  <td className="mono">{m.code}</td>
                  <td><span className="link">{m.name}</span></td>
                  <td className="mono">{m.event}</td>
                  <td><Badge tone="accent">{m.kind}</Badge></td>
                  <td className="mono" style={{ fontSize: 12 }}>{m.key}</td>
                  <td className="mono">{m.target}</td>
                  <td><StatusBadge value={m.status} /></td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
        {pager}
      </Card>

      <Drawer open={!!detail} onClose={() => setDetail(null)} title={detail ? `事件映射 · ${detail.name}` : ''}
        footer={<><Btn onClick={() => setDetail(null)}>关闭</Btn><Btn variant="primary" onClick={() => { toast('ok', '已保存（原型演示）'); setDetail(null) }}>保存</Btn></>}>
        {detail && (
          <div className="table-wrap">
            <table className="dt">
              <thead><tr><th>组合键值</th><th>映射结果</th><th>生效区间</th></tr></thead>
              <tbody>
                <tr><td className="mono">WECHAT + PAY</td><td>10020101 基本户-工商银行</td><td className="mono">[2026-01-01, ∞)</td></tr>
                <tr><td className="mono">ALIPAY + PAY</td><td>10020101 基本户-工商银行</td><td className="mono">[2026-01-01, ∞)</td></tr>
                <tr><td className="mono">UNIONPAY + PAY</td><td>10020102 基本户-招商银行</td><td className="mono">[2026-01-01, ∞)</td></tr>
              </tbody>
            </table>
          </div>
        )}
      </Drawer>
    </div>
  )
}
