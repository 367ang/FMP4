import { useState } from 'react'
import { Download, Plus, Upload } from 'lucide-react'
import { Badge, Btn, Card, Drawer, Input, PageHeader, StatusBadge, usePager } from '@/components/ui'
import { useToast } from '@/components/ui/Toast'
import { interfaces } from '@/mock/data'

const FIELD_DEFS = [
  { name: 'bizNo', label: '业务单据号', type: '字符(64)', required: true, unique: true },
  { name: 'transDate', label: '交易日期', type: 'DATE', required: true, unique: false },
  { name: 'amount', label: '金额', type: 'NUMERIC(28,2)', required: true, unique: false },
  { name: 'direction', label: '收付方向', type: '值集(VS_DIRECTION)', required: true, unique: false },
  { name: 'channel', label: '支付渠道', type: '值集(VS_PAY_CHANNEL)', required: true, unique: false },
  { name: 'currency', label: '币种', type: '字符(3)', required: true, unique: false },
  { name: 'payer', label: '付款方', type: '字符(128)', required: false, unique: false },
  { name: 'payee', label: '收款方', type: '字符(128)', required: false, unique: false },
  { name: 'remark', label: '备注', type: '字符(500)', required: false, unique: false },
]

export default function Interfaces() {
  const toast = useToast()
  const { data, pager } = usePager(interfaces)
  const [detail, setDetail] = useState<(typeof interfaces)[0] | null>(null)

  return (
    <div className="page">
      <PageHeader title="接口定义" desc="上游业务系统经统一接口推送数据 · 业务唯一键防重 · 发布后生成不可变契约"
        actions={<>
          <Btn><Upload size={14} /> 导入配置模板</Btn>
          <Btn variant="primary" onClick={() => toast('info', '新建接口（原型演示）')}><Plus size={14} /> 新建接口</Btn>
        </>} />
      <Card>
        <div className="filter-bar">
          <div className="filter-item"><label>接口编码 / 名称</label><Input placeholder="如 PAY_ORDER" /></div>
          <div className="filter-actions"><Btn variant="ghost">重置</Btn><Btn variant="primary">查询</Btn></div>
        </div>
        <div className="table-wrap">
          <table className="dt">
            <thead><tr><th>接口编码</th><th>名称</th><th>来源系统</th><th>版本</th><th>业务唯一键</th><th>字段数</th><th>今日接入</th><th>状态</th><th>操作</th></tr></thead>
            <tbody>
              {data.map((it) => (
                <tr key={it.code} className="clickable" onClick={() => setDetail(it)}>
                  <td className="mono">{it.code}</td>
                  <td><span className="link">{it.name}</span></td>
                  <td>{it.source}</td>
                  <td><Badge tone="accent">{it.version}</Badge></td>
                  <td className="mono">{it.uniqueKey}</td>
                  <td className="num">{it.fields}</td>
                  <td className="num">{it.today.toLocaleString()}</td>
                  <td><StatusBadge value={it.status} /></td>
                  <td onClick={(e) => e.stopPropagation()}>
                    <span className="link" onClick={() => toast('ok', `已导出 ${it.code} 配置模板（原型演示）`)}><Download size={12} style={{ verticalAlign: -2 }} /> 导出</span>
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
        {pager}
      </Card>

      <Drawer open={!!detail} onClose={() => setDetail(null)} wide title={detail ? `接口 · ${detail.code} ${detail.name}` : ''}
        footer={<><Btn onClick={() => setDetail(null)}>关闭</Btn>{detail?.status === 'DRAFT' && <Btn variant="accent" onClick={() => toast('ok', '契约校验通过，接口已发布（原型演示）')}>发布</Btn>}</>}>
        {detail && (
          <>
            <div className="dl" style={{ marginBottom: 8 }}>
              <dt>接入地址</dt><dd className="mono">POST /api/v1/ingestion/{detail.code.toLowerCase()}/records</dd>
              <dt>认证方式</dt><dd>Idempotency-Key + HMAC-SHA256 签名</dd>
              <dt>业务唯一键</dt><dd className="mono">{detail.uniqueKey} → source_record_key</dd>
              <dt>防重口径</dt><dd>同报文哈希直接返回原结果；不同报文仅在目标为 NEW 时按更正递增版本</dd>
            </div>
            <div className="section-title">行字段定义</div>
            <div className="table-wrap">
              <table className="dt">
                <thead><tr><th>字段</th><th>显示名</th><th>类型</th><th>必输</th><th>唯一键</th></tr></thead>
                <tbody>
                  {FIELD_DEFS.map((f) => (
                    <tr key={f.name}>
                      <td className="mono">{f.name}</td><td>{f.label}</td><td className="mono">{f.type}</td>
                      <td>{f.required ? <Badge tone="red">必输</Badge> : '—'}</td>
                      <td>{f.unique ? <Badge tone="blue">唯一键</Badge> : '—'}</td>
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
