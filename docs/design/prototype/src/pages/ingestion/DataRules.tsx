import { useState } from 'react'
import { Plus } from 'lucide-react'
import { Badge, Btn, Card, Drawer, PageHeader, StatusBadge, usePager } from '@/components/ui'
import { useToast } from '@/components/ui/Toast'
import { dataRules } from '@/mock/data'

const RULE_FIELDS = [
  { target: 'biz_no', source: 'bizNo', mode: '字段传递', sign: '+', extra: '' },
  { target: 'trans_date', source: 'transDate', mode: '字段传递', sign: '+', extra: '' },
  { target: 'amount', source: 'amount', mode: '字段传递', sign: '+', extra: '缺失→验证失败' },
  { target: 'direction', source: 'direction', mode: '值集映射', sign: '+', extra: 'VS_DIRECTION' },
  { target: 'channel', source: 'channel', mode: '值集映射', sign: '+', extra: 'MAP_CHANNEL' },
  { target: 'currency', source: '—', mode: '常数', sign: '+', extra: 'CNY' },
  { target: 'accounting_date', source: 'transDate', mode: '字段传递', sign: '+', extra: '账务日期归期' },
  { target: 'org_id', source: '—', mode: '常数', sign: '+', extra: 'DEFAULT_ORG' },
  { target: 'book_id', source: '—', mode: '常数', sign: '+', extra: 'DEFAULT_BOOK' },
]

export default function DataRules() {
  const toast = useToast()
  const { data, pager } = usePager(dataRules)
  const [detail, setDetail] = useState<(typeof dataRules)[0] | null>(null)

  return (
    <div className="page">
      <PageHeader title="数据规则" desc="接口 → 目标表的字段级转换规则 · 绑定身份（接口+目标表）创建后不可修改"
        actions={<Btn variant="primary" onClick={() => toast('info', '新建数据规则（原型演示）')}><Plus size={14} /> 新建规则</Btn>} />
      <Card>
        <div className="table-wrap">
          <table className="dt">
            <thead><tr><th>规则编码</th><th>名称</th><th>绑定接口</th><th>目标表</th><th>写入方式</th><th>字段数</th><th>状态</th><th>操作</th></tr></thead>
            <tbody>
              {data.map((r) => (
                <tr key={r.code} className="clickable" onClick={() => setDetail(r)}>
                  <td className="mono">{r.code}</td>
                  <td><span className="link">{r.name}</span></td>
                  <td className="mono">{r.interface}</td>
                  <td className="mono">{r.target}</td>
                  <td><Badge tone="blue">{r.mode}</Badge></td>
                  <td className="num">{r.fields}</td>
                  <td><StatusBadge value={r.status} /></td>
                  <td onClick={(e) => e.stopPropagation()}><span className="link">字段配置</span></td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
        {pager}
      </Card>

      <Drawer open={!!detail} onClose={() => setDetail(null)} wide title={detail ? `数据规则 · ${detail.name}` : ''}
        footer={<><Btn onClick={() => setDetail(null)}>关闭</Btn><Btn variant="primary" onClick={() => toast('ok', '已保存（原型演示）')}>保存</Btn></>}>
        {detail && (
          <>
            <div className="dl" style={{ marginBottom: 8 }}>
              <dt>绑定关系</dt><dd><span className="mono">{detail.interface}</span> → <span className="mono">{detail.target}</span> <Badge tone="gray">不可变更</Badge></dd>
              <dt>写入方式</dt><dd>{detail.mode}（按 source_record_key 判重）</dd>
            </div>
            <div className="section-title">字段转换明细</div>
            <div className="table-wrap">
              <table className="dt">
                <thead><tr><th>目标字段</th><th>取值方式</th><th>来源字段 / 常量</th><th>符号</th><th>映射 / 说明</th></tr></thead>
                <tbody>
                  {RULE_FIELDS.map((f) => (
                    <tr key={f.target}>
                      <td className="mono">{f.target}</td>
                      <td><Badge tone={f.mode === '字段传递' ? 'gray' : f.mode === '值集映射' ? 'accent' : 'blue'}>{f.mode}</Badge></td>
                      <td className="mono">{f.source}</td>
                      <td>{f.sign}</td>
                      <td style={{ color: 'var(--text-2)' }}>{f.extra || '—'}</td>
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
