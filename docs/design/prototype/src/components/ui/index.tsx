import { useState, type ReactNode, type ButtonHTMLAttributes, type SelectHTMLAttributes, type InputHTMLAttributes } from 'react'
import { X } from 'lucide-react'
import './ui.css'

/* ---------- Button ---------- */
type BtnProps = ButtonHTMLAttributes<HTMLButtonElement> & {
  variant?: 'default' | 'primary' | 'accent' | 'danger' | 'ghost'
  size?: 'sm'
}
export function Btn({ variant, size, className = '', ...rest }: BtnProps) {
  const cls = ['btn', variant && `btn-${variant}`, size && 'btn-sm', className].filter(Boolean).join(' ')
  return <button className={cls} {...rest} />
}

/* ---------- Badge ---------- */
export type BadgeTone = 'green' | 'amber' | 'red' | 'blue' | 'gray' | 'accent'
export function Badge({ tone = 'gray', children }: { tone?: BadgeTone; children: ReactNode }) {
  return (
    <span className={`badge badge-${tone}`}>
      <span className="dot" />
      {children}
    </span>
  )
}

/* ---------- 状态字典：统一颜色与文案 ---------- */
const STATUS_MAP: Record<string, { label: string; tone: BadgeTone }> = {
  NEW: { label: '待生成', tone: 'blue' },
  NO_POSTING: { label: '无需建账', tone: 'gray' },
  GENERATED: { label: '已生成', tone: 'green' },
  GENERATED_ERROR: { label: '生成失败', tone: 'red' },
  REV_GENERATED: { label: '已红冲', tone: 'amber' },
  PENDING: { label: '待复核', tone: 'amber' },
  APPROVED: { label: '复核通过', tone: 'green' },
  REJECTED: { label: '已驳回', tone: 'red' },
  NOT_REQUIRED: { label: '无需复核', tone: 'gray' },
  EFFECTIVE: { label: '有效', tone: 'green' },
  INACTIVE: { label: '未生效', tone: 'gray' },
  ROLLED_BACK: { label: '已回滚', tone: 'gray' },
  DRAFT: { label: '草稿', tone: 'gray' },
  FROZEN: { label: '已冻结', tone: 'accent' },
  DISABLED: { label: '已停用', tone: 'gray' },
  PUBLISHED: { label: '已发布', tone: 'green' },
  RUNNING: { label: '执行中', tone: 'blue' },
  SUCCEEDED: { label: '成功', tone: 'green' },
  PARTIAL_FAILED: { label: '部分失败', tone: 'amber' },
  FAILED: { label: '失败', tone: 'red' },
  INTERRUPTED: { label: '已中断', tone: 'gray' },
  ENABLED: { label: '启用', tone: 'green' },
  VALID: { label: '验证通过', tone: 'green' },
  INVALID: { label: '验证失败', tone: 'red' },
  SYNCED: { label: '已同步', tone: 'green' },
  CHECK_PASSED: { label: '检查通过', tone: 'green' },
  HAS_EXCEPTION: { label: '存在异常', tone: 'red' },
  FROZEN_SUBJ: { label: '已冻结', tone: 'gray' },
  NORMAL: { label: '正常', tone: 'green' },
  REVERSED: { label: '已被红冲', tone: 'amber' },
}
export function StatusBadge({ value }: { value: string }) {
  const s = STATUS_MAP[value] ?? { label: value, tone: 'gray' as BadgeTone }
  return <Badge tone={s.tone}>{s.label}</Badge>
}

/* ---------- 金额 ---------- */
export function Amount({ value, negative }: { value: string | number; negative?: boolean }) {
  const n = typeof value === 'number' ? value : parseFloat(value)
  const text = n.toLocaleString('zh-CN', { minimumFractionDigits: 2, maximumFractionDigits: 2 })
  return (
    <span className="num" style={{ color: negative || n < 0 ? 'var(--red)' : undefined, textAlign: 'right', display: 'inline-block', width: '100%' }}>
      {text}
    </span>
  )
}

/* ---------- Input / Select ---------- */
export function Input(props: InputHTMLAttributes<HTMLInputElement> & { err?: boolean }) {
  const { err, ...rest } = props
  return <input className={`input${err ? ' err' : ''}`} {...rest} />
}
export function Select(props: SelectHTMLAttributes<HTMLSelectElement>) {
  return <select className="select" {...props} />
}

/* ---------- PageHeader ---------- */
export function PageHeader({ title, desc, actions }: { title: string; desc?: string; actions?: ReactNode }) {
  return (
    <div className="page-header">
      <div>
        <h1 className="page-title">{title}</h1>
        {desc && <p className="page-desc">{desc}</p>}
      </div>
      {actions && <div className="page-actions">{actions}</div>}
    </div>
  )
}

/* ---------- Card ---------- */
export function Card({ children, style }: { children: ReactNode; style?: React.CSSProperties }) {
  return (
    <div className="card" style={style}>
      {children}
    </div>
  )
}

/* ---------- Drawer ---------- */
export function Drawer({
  open,
  onClose,
  title,
  children,
  footer,
  wide,
}: {
  open: boolean
  onClose: () => void
  title: string
  children: ReactNode
  footer?: ReactNode
  wide?: boolean
}) {
  if (!open) return null
  return (
    <>
      <div className="drawer-mask" onClick={onClose} />
      <div className={`drawer${wide ? ' wide' : ''}`}>
        <div className="drawer-head">
          <span className="drawer-title">{title}</span>
          <Btn variant="ghost" size="sm" onClick={onClose} aria-label="关闭">
            <X size={16} />
          </Btn>
        </div>
        <div className="drawer-body">{children}</div>
        {footer && <div className="drawer-foot">{footer}</div>}
      </div>
    </>
  )
}

/* ---------- Modal（危险操作二次确认） ---------- */
export function ConfirmModal({
  open,
  title,
  danger,
  children,
  confirmText = '确认',
  onConfirm,
  onClose,
}: {
  open: boolean
  title: string
  danger?: boolean
  children: ReactNode
  confirmText?: string
  onConfirm: () => void
  onClose: () => void
}) {
  if (!open) return null
  return (
    <div className="modal-mask" onClick={onClose}>
      <div className="modal" onClick={(e) => e.stopPropagation()}>
        <div className="modal-head">{title}</div>
        <div className="modal-body">{children}</div>
        <div className="modal-foot">
          <Btn onClick={onClose}>取消</Btn>
          <Btn variant={danger ? 'danger' : 'primary'} onClick={onConfirm}>
            {confirmText}
          </Btn>
        </div>
      </div>
    </div>
  )
}

/* ---------- Tabs ---------- */
export function Tabs({ items, active, onChange }: { items: { key: string; label: string }[]; active: string; onChange: (k: string) => void }) {
  return (
    <div className="tabs">
      {items.map((it) => (
        <button key={it.key} className={it.key === active ? 'on' : ''} onClick={() => onChange(it.key)}>
          {it.label}
        </button>
      ))}
    </div>
  )
}

/* ---------- StatCard ---------- */
export function StatCards({ items }: { items: { label: string; value: ReactNode; sub?: string }[] }) {
  return (
    <div className="stat-grid">
      {items.map((s, i) => (
        <div className="card stat" key={i}>
          <div className="s-label">{s.label}</div>
          <div className="s-value">{s.value}</div>
          {s.sub && <div className="s-sub">{s.sub}</div>}
        </div>
      ))}
    </div>
  )
}

/* ---------- 本地分页（原型） ---------- */
export function usePager<T>(rows: T[], pageSize = 8) {
  const [page, setPage] = useState(1)
  const total = rows.length
  const pages = Math.max(1, Math.ceil(total / pageSize))
  const cur = Math.min(page, pages)
  const data = rows.slice((cur - 1) * pageSize, cur * pageSize)
  const pager = (
    <div className="pager">
      <span>
        共 {total} 条 · 第 {cur}/{pages} 页
      </span>
      <div className="pager-btns">
        {Array.from({ length: pages }, (_, i) => i + 1).map((p) => (
          <Btn key={p} size="sm" className={p === cur ? 'on' : ''} onClick={() => setPage(p)}>
            {p}
          </Btn>
        ))}
      </div>
    </div>
  )
  return { data, pager, reset: () => setPage(1) }
}

export function Empty({ text = '暂无数据' }: { text?: string }) {
  return <div className="empty">{text}</div>
}
