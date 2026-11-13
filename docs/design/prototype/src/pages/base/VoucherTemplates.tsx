import { useState } from 'react'
import { Copy, Plus } from 'lucide-react'
import { Badge, Btn, Card, ConfirmModal, Drawer, PageHeader, Select, StatusBadge, usePager } from '@/components/ui'
import { useToast } from '@/components/ui/Toast'
import { voucherTemplates } from '@/mock/data'

const FIELDS = [
  { name: 'subject_code', label: '科目编码', type: '字符(20)', required: true, summary: true, reverse: true },
  { name: 'direction', label: '借贷方向', type: '枚举(借/贷)', required: true, summary: false, reverse: true },
  { name: 'amount', label: '金额', type: 'NUMERIC(28,2)', required: true, summary: true, reverse: true },
  { name: 'currency', label: '币种', type: '字符(3)', required: true, summary: true, reverse: true },
  { name: 'biz_no', label: '业务单据号', type: '字符(64)', required: true, summary: true, reverse: true },
  { name: 'summary', label: '摘要', type: '字符(200)', required: true, summary: false, reverse: true },
  { name: 'channel', label: '支付渠道', type: '值集(VS_PAY_CHANNEL)', required: false, summary: true, reverse: true },
  { name: 'remark_ext', label: '扩展备注', type: '字符(500)', required: false, summary: false, reverse: false },
]

export default function VoucherTemplates() {
  const toast = useToast()
  const { data, pager } = usePager(voucherTemplates)
  const [detail, setDetail] = useState<(typeof voucherTemplates)[0] | null>(null)
  const [confirmDel, setConfirmDel] = useState<(typeof voucherTemplates)[0] | null>(null)

  return (
    <div className="page">
      <PageHeader title="凭证表定义" desc="定义凭证头行结构与必输/汇总/反冲属性 · 冻结版本进入不可变发布快照"
        actions={<Btn variant="primary" onClick={() => toast('info', '新建凭证表（原型演示）')}><Plus size={14} /> 新建凭证表</Btn>} />
      <Card>
        <div className="filter-bar">
          <div className="filter-item"><label>状态</label><Select><option value="">全部</option><option>已冻结</option><option>草稿</option></Select></div>
          <div className="filter-actions"><Btn variant="primary">查询</Btn></div>
        </div>
        <div className="table-wrap">
          <table className="dt">
            <thead><tr><th>编码</th><th>名称</th><th>版本</th><th>字段数</th><th>必输</th><th>被引用</th><th>状态</th><th>操作</th></tr></thead>
            <tbody>
              {data.map((t) => (
                <tr key={t.code} className="clickable" onClick={() => setDetail(t)}>
                  <td className="mono">{t.code}</td>
                  <td><span className="link">{t.name}</span></td>
                  <td><Badge tone="accent">{t.version}</Badge></td>
                  <td className="num">{t.fields}</td>
                  <td className="num">{t.required}</td>
                  <td>{t.refs > 0 ? <Badge tone="blue">{t.refs} 处</Badge> : '—'}</td>
                  <td><StatusBadge value={t.status} /></td>
                  <td onClick={(e) => e.stopPropagation()}>
                    <span className="link"><Copy size={12} style={{ verticalAlign: -2 }} /> 复制</span>{' · '}
                    <span className="link" style={{ color: 'var(--red)' }} onClick={() => setConfirmDel(t)}>删除</span>
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
        {pager}
      </Card>

      <Drawer open={!!detail} onClose={() => setDetail(null)} wide title={detail ? `凭证表 · ${detail.name}（${detail.version}）` : ''}
        footer={<><Btn onClick={() => setDetail(null)}>关闭</Btn>{detail?.status === 'DRAFT' && <Btn variant="accent" onClick={() => toast('ok', '冻结前校验通过，已发布快照（原型演示）')}>冻结发布</Btn>}</>}>
        <div className="section-title">行字段配置</div>
        <div className="table-wrap">
          <table className="dt">
            <thead><tr><th>字段</th><th>显示名</th><th>类型</th><th>必输</th><th>参与汇总</th><th>红冲反冲</th></tr></thead>
            <tbody>
              {FIELDS.map((f) => (
                <tr key={f.name}>
                  <td className="mono">{f.name}</td>
                  <td>{f.label}</td>
                  <td className="mono">{f.type}</td>
                  <td>{f.required ? <Badge tone="red">必输</Badge> : '—'}</td>
                  <td>{f.summary ? <Badge tone="blue">汇总维度</Badge> : '—'}</td>
                  <td>{f.reverse ? '随红冲取反' : '复制原值'}</td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
        <div style={{ marginTop: 12, fontSize: 12, color: 'var(--text-3)' }}>
          生效区间统一为 [effective_from, effective_to)；冻结后内容不可变，「解冻」将复制为新草稿版本。
        </div>
      </Drawer>

      <ConfirmModal open={!!confirmDel} danger title="删除凭证表" confirmText="确认删除" onClose={() => setConfirmDel(null)}
        onConfirm={() => {
          if (confirmDel && confirmDel.refs > 0) toast('err', `删除失败：「${confirmDel.name}」已被 ${confirmDel.refs} 处会计分类引用`)
          else toast('ok', '已删除（原型演示）')
          setConfirmDel(null)
        }}>
        即将删除凭证表「{confirmDel?.name}」。已被会计分类引用的凭证表不可删除。
      </ConfirmModal>
    </div>
  )
}
