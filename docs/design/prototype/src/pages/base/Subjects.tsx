import { useMemo, useState } from 'react'
import { Plus, Upload, Download } from 'lucide-react'
import { Badge, Btn, Card, ConfirmModal, Drawer, Input, PageHeader, Select, StatusBadge, usePager } from '@/components/ui'
import { useToast } from '@/components/ui/Toast'
import { subjects } from '@/mock/data'

export default function Subjects() {
  const toast = useToast()
  const [kw, setKw] = useState('')
  const [level, setLevel] = useState('')
  const rows = useMemo(
    () => subjects.filter((s) => (!kw || s.code.includes(kw) || s.name.includes(kw)) && (!level || String(s.level) === level)),
    [kw, level],
  )
  const { data, pager, reset } = usePager(rows)
  const [editing, setEditing] = useState<(typeof subjects)[0] | null>(null)
  const [confirm, setConfirm] = useState<{ type: 'freeze' | 'delete'; row: (typeof subjects)[0] } | null>(null)

  return (
    <div className="page">
      <PageHeader
        title="科目管理"
        desc="三级科目体系 · 编码/属性/级别一经使用不可修改 · 分录仅允许落末级（三级）科目"
        actions={
          <>
            <Btn><Upload size={14} /> 初始化导入</Btn>
            <Btn><Download size={14} /> 导出</Btn>
            <Btn variant="primary" onClick={() => setEditing({ code: '', name: '', level: 3, type: '资产', direction: '借', status: 'NORMAL', children: 0 })}>
              <Plus size={14} /> 新增科目
            </Btn>
          </>
        }
      />
      <Card>
        <div className="filter-bar">
          <div className="filter-item">
            <label>科目编码 / 名称</label>
            <Input placeholder="如 1002 或 银行存款" value={kw} onChange={(e) => { setKw(e.target.value); reset() }} />
          </div>
          <div className="filter-item">
            <label>级别</label>
            <Select value={level} onChange={(e) => { setLevel(e.target.value); reset() }}>
              <option value="">全部</option>
              <option value="1">一级</option>
              <option value="2">二级</option>
              <option value="3">三级（末级）</option>
            </Select>
          </div>
          <div className="filter-actions">
            <Btn variant="ghost" onClick={() => { setKw(''); setLevel(''); reset() }}>重置</Btn>
            <Btn variant="primary">查询</Btn>
          </div>
        </div>
        <div className="table-wrap">
          <table className="dt">
            <thead>
              <tr><th>科目编码</th><th>科目名称</th><th>级别</th><th>类别</th><th>余额方向</th><th>下级数</th><th>状态</th><th style={{ width: 180 }}>操作</th></tr>
            </thead>
            <tbody>
              {data.map((s) => (
                <tr key={s.code}>
                  <td className="mono">{s.code}</td>
                  <td>
                    <span style={{ paddingLeft: (s.level - 1) * 18, display: 'inline-block' }}>{s.name}</span>
                  </td>
                  <td><Badge tone={s.level === 3 ? 'accent' : 'gray'}>{s.level === 3 ? '三级 · 末级' : `${s.level} 级`}</Badge></td>
                  <td>{s.type}</td>
                  <td>{s.direction}方</td>
                  <td className="num">{s.children}</td>
                  <td><StatusBadge value={s.status} /></td>
                  <td>
                    <span className="link" onClick={() => setEditing(s)}>修改说明</span>{' · '}
                    <span className="link" onClick={() => setConfirm({ type: 'freeze', row: s })}>{s.status === 'NORMAL' ? '冻结' : '解冻'}</span>{' · '}
                    <span className="link" style={{ color: 'var(--red)' }} onClick={() => setConfirm({ type: 'delete', row: s })}>删除</span>
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
        {pager}
      </Card>

      <Drawer open={!!editing} onClose={() => setEditing(null)} title={editing?.code ? `修改科目 · ${editing.code}` : '新增科目'}
        footer={<><Btn onClick={() => setEditing(null)}>取消</Btn><Btn variant="primary" onClick={() => { toast('ok', '已保存（原型演示）'); setEditing(null) }}>保存</Btn></>}>
        {editing && (
          <div className="form-grid">
            <div className="form-item"><label>科目编码<span className="req">*</span></label><Input value={editing.code} disabled={!!editing.code} placeholder="如 10020103" /></div>
            <div className="form-item"><label>科目名称<span className="req">*</span></label><Input defaultValue={editing.name} /></div>
            <div className="form-item"><label>级别</label><Select defaultValue={String(editing.level)} disabled={!!editing.code}><option value="1">一级</option><option value="2">二级</option><option value="3">三级</option></Select></div>
            <div className="form-item"><label>类别</label><Select defaultValue={editing.type}><option>资产</option><option>负债</option><option>权益</option><option>损益</option><option>成本</option></Select></div>
            <div className="form-item"><label>余额方向</label><Select defaultValue={editing.direction}><option>借</option><option>贷</option></Select></div>
            <div className="form-item"><label>上级科目</label><Select><option>100201 银行存款-基本户</option><option>112201 应收账款-客户</option></Select></div>
            <div className="form-item full"><label>说明</label><textarea className="input" rows={3} placeholder="科目用途说明（可修改项）" /></div>
            <div className="form-item full" style={{ fontSize: 12, color: 'var(--text-3)' }}>
              编码、属性、级别创建后不可修改；已被分录引用的科目不可删除，仅可冻结。
            </div>
          </div>
        )}
      </Drawer>

      <ConfirmModal
        open={!!confirm}
        danger
        title={confirm?.type === 'delete' ? '删除科目' : confirm?.row.status === 'NORMAL' ? '冻结科目' : '解冻科目'}
        confirmText={confirm?.type === 'delete' ? '确认删除' : '确认'}
        onClose={() => setConfirm(null)}
        onConfirm={() => {
          if (confirm?.type === 'delete' && confirm.row.code === '22020101') toast('err', '删除失败：该科目已被分录引用，不可物理删除')
          else toast('ok', '操作成功（原型演示）')
          setConfirm(null)
        }}
      >
        {confirm?.type === 'delete'
          ? `即将删除科目「${confirm.row.code} ${confirm.row.name}」。删除前将校验其未被任何分录、规则引用；已引用科目将被拦截。`
          : `即将${confirm?.row.status === 'NORMAL' ? '冻结' : '解冻'}科目「${confirm?.row.code} ${confirm?.row.name}」。冻结后新分录不可再使用该科目，历史凭证不受影响。`}
      </ConfirmModal>
    </div>
  )
}
