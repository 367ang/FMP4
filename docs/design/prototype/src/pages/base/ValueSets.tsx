import { useState } from 'react'
import { Plus } from 'lucide-react'
import { Badge, Btn, Card, Drawer, Input, PageHeader, Select, StatusBadge, usePager } from '@/components/ui'
import { useToast } from '@/components/ui/Toast'
import { valueSets } from '@/mock/data'

const ITEMS: Record<string, { value: string; label: string; status: string }[]> = {
  VS_PAY_CHANNEL: [
    { value: 'ONLINE', label: '线上渠道', status: 'NORMAL' },
    { value: 'OFFLINE', label: '线下渠道', status: 'NORMAL' },
    { value: 'WECHAT', label: '微信支付', status: 'NORMAL' },
    { value: 'ALIPAY', label: '支付宝', status: 'NORMAL' },
    { value: 'UNIONPAY', label: '银联', status: 'NORMAL' },
    { value: 'CASH', label: '现金', status: 'DISABLED' },
  ],
}

export default function ValueSets() {
  const toast = useToast()
  const { data, pager } = usePager(valueSets)
  const [detail, setDetail] = useState<(typeof valueSets)[0] | null>(null)

  return (
    <div className="page">
      <PageHeader title="值集字典" desc="为接口、映射、规则提供统一取值范围 · 被引用的值集不可物理删除"
        actions={<Btn variant="primary" onClick={() => toast('info', '打开新建值集表单（原型演示）')}><Plus size={14} /> 新建值集</Btn>} />
      <Card>
        <div className="filter-bar">
          <div className="filter-item"><label>值集编码 / 名称</label><Input placeholder="输入关键字" /></div>
          <div className="filter-item"><label>状态</label><Select><option value="">全部</option><option>已冻结</option><option>草稿</option><option>已停用</option></Select></div>
          <div className="filter-actions"><Btn variant="ghost">重置</Btn><Btn variant="primary">查询</Btn></div>
        </div>
        <div className="table-wrap">
          <table className="dt">
            <thead><tr><th>值集编码</th><th>名称</th><th>值项数</th><th>被引用</th><th>状态</th><th>更新时间</th><th>操作</th></tr></thead>
            <tbody>
              {data.map((v) => (
                <tr key={v.code} className="clickable" onClick={() => setDetail(v)}>
                  <td className="mono">{v.code}</td>
                  <td><span className="link">{v.name}</span></td>
                  <td className="num">{v.items}</td>
                  <td>{v.refs > 0 ? <Badge tone="blue">{v.refs} 处引用</Badge> : <span style={{ color: 'var(--text-3)' }}>未引用</span>}</td>
                  <td><StatusBadge value={v.status} /></td>
                  <td className="mono">{v.updatedAt}</td>
                  <td><span className="link">维护值项</span>{' · '}<span className="link">引用查看</span></td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
        {pager}
      </Card>

      <Drawer open={!!detail} onClose={() => setDetail(null)} title={detail ? `值项维护 · ${detail.name}` : ''} wide
        footer={<><Btn onClick={() => setDetail(null)}>关闭</Btn><Btn variant="primary" onClick={() => toast('ok', '值项已保存（原型演示）')}>保存</Btn></>}>
        {detail && (
          <>
            <div className="dl" style={{ marginBottom: 16 }}>
              <dt>值集编码</dt><dd className="mono">{detail.code}</dd>
              <dt>状态</dt><dd><StatusBadge value={detail.status} /></dd>
              <dt>被引用</dt><dd>{detail.refs} 处（接口字段 1 · 映射 1 · 规则 1）</dd>
            </div>
            <div className="section-title">值项列表</div>
            <div className="table-wrap">
              <table className="dt">
                <thead><tr><th>值</th><th>显示名</th><th>状态</th><th>生效区间</th><th>操作</th></tr></thead>
                <tbody>
                  {(ITEMS[detail.code] ?? ITEMS.VS_PAY_CHANNEL).map((it) => (
                    <tr key={it.value}>
                      <td className="mono">{it.value}</td>
                      <td>{it.label}</td>
                      <td><StatusBadge value={it.status} /></td>
                      <td className="mono">[2026-01-01, ∞)</td>
                      <td><span className="link">停用</span></td>
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>
            <div style={{ marginTop: 12 }}><Btn size="sm"><Plus size={13} /> 添加值项</Btn></div>
          </>
        )}
      </Drawer>
    </div>
  )
}
