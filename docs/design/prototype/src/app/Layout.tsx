import { NavLink, Outlet, useLocation } from 'react-router-dom'
import { useMemo, useState } from 'react'
import {
  BookOpen, Database, Cog, FileEdit, BarChart3, Timer, ChevronDown, Search, Bell, CircleUser, Layers,
} from 'lucide-react'
import './layout.css'

const MENUS = [
  {
    key: 'base', label: '基础管理', icon: BookOpen,
    children: [
      { to: '/base/subjects', label: '科目管理' },
      { to: '/base/value-sets', label: '值集字典' },
      { to: '/base/voucher-templates', label: '凭证表定义' },
    ],
  },
  {
    key: 'ingestion', label: '数据引擎', icon: Database,
    children: [
      { to: '/ingestion/interfaces', label: '接口定义' },
      { to: '/ingestion/data-rules', label: '数据规则' },
      { to: '/ingestion/filter-groups', label: '条件组' },
      { to: '/ingestion/mappings', label: '数据映射' },
      { to: '/ingestion/import-data', label: '导入数据查看' },
    ],
  },
  {
    key: 'engine', label: '会计引擎', icon: Cog,
    children: [
      { to: '/engine/event-sources', label: '事件来源' },
      { to: '/engine/events', label: '会计事件' },
      { to: '/engine/classes', label: '会计分类与规则' },
      { to: '/engine/mappings', label: '映射维护' },
    ],
  },
  {
    key: 'posting', label: '账务处理', icon: FileEdit,
    children: [
      { to: '/posting/event-accounting', label: '事件账务' },
      { to: '/posting/manual-vouchers', label: '手工凭证' },
      { to: '/posting/close-check', label: '关账检查' },
    ],
  },
  {
    key: 'reports', label: '查询报表', icon: BarChart3,
    children: [
      { to: '/reports/vouchers', label: '凭证分录' },
      { to: '/reports/ledger', label: '科目明细账' },
      { to: '/reports/balances', label: '科目余额表' },
      { to: '/reports/reconciliation', label: '业财对账' },
    ],
  },
  {
    key: 'jobs', label: '任务中心', icon: Timer,
    children: [{ to: '/jobs/scheduled', label: '计划任务与运行日志' }],
  },
]

export default function Layout() {
  const location = useLocation()
  const activeTop = useMemo(() => '/' + (location.pathname.split('/')[1] ?? ''), [location.pathname])
  const [openKeys, setOpenKeys] = useState<string[]>(() => MENUS.map((m) => m.key))

  const toggle = (key: string) =>
    setOpenKeys((prev) => (prev.includes(key) ? prev.filter((k) => k !== key) : [...prev, key]))

  return (
    <div className="layout">
      <aside className="sidebar">
        <div className="sb-brand">
          <div className="sb-logo"><Layers size={16} /></div>
          <div>
            <div className="sb-name">FMP4 会计中台</div>
            <div className="sb-sub">P0 · 一期原型</div>
          </div>
        </div>
        <div className="sb-search">
          <Search size={13} />
          <input placeholder="搜索菜单 / 单据号" />
        </div>
        <nav className="sb-nav">
          {MENUS.map((m) => {
            const Icon = m.icon
            const isActive = activeTop === `/${m.key}`
            const open = openKeys.includes(m.key)
            return (
              <div key={m.key} className="sb-group">
                <button className={`sb-item sb-parent${isActive ? ' active' : ''}`} onClick={() => toggle(m.key)}>
                  <Icon size={15} className="sb-icon" />
                  <span className="sb-label">{m.label}</span>
                  <ChevronDown size={13} className={`sb-arrow${open ? ' open' : ''}`} />
                </button>
                <div className={`sb-children${open ? ' open' : ''}`}>
                  {m.children.map((c) => (
                    <NavLink key={c.to} to={c.to} className={({ isActive }) => `sb-item sb-child${isActive ? ' active' : ''}`}>
                      {c.label}
                    </NavLink>
                  ))}
                </div>
              </div>
            )
          })}
        </nav>
        <div className="sb-footer">
          <CircleUser size={15} />
          <div className="sb-user">
            <div className="sb-user-name">王会计</div>
            <div className="sb-user-role">核算会计 · 默认账套</div>
          </div>
        </div>
      </aside>

      <div className="main">
        <header className="topbar">
          <div className="tb-org">
            <span className="tb-org-name">默认组织 / 默认账套</span>
            <span className="tb-period">会计期间：2026-11</span>
          </div>
          <div className="tb-right">
            <button className="tb-icon-btn" aria-label="通知"><Bell size={16} /><i className="tb-dot" /></button>
            <div className="tb-avatar">王</div>
          </div>
        </header>
        <main className="content">
          <Outlet />
        </main>
      </div>
    </div>
  )
}
