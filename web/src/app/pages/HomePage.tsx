import PageShell from '@/components/PageShell';
import Panel from '@/components/Panel';

/**
 * 首页（P1 骨架）：P5 已交付，入口从左侧菜单进入各能力域。
 * 视觉：PageShell + Panel，不再用页面级 Card。
 */
function HomePage() {
  return (
    <PageShell
      title="首页"
      description="FMP4 会计中台 · 一期 P0 核算能力闭环（配置 → 数据引擎 → 会计引擎 → 账务处理 → 查询报表）。"
    >
      <Panel padded>
        <p style={{ margin: 0, fontSize: 13, color: 'var(--fg-2)', lineHeight: 1.7 }}>
          从左侧菜单进入各能力域：基础管理维护科目/值集/凭证表；数据引擎配置接口、数据规则与导入查看；
          会计引擎配置事件来源、会计事件、分类与分录规则；账务处理完成事件账务、手工凭证与凭证查询；
          查询报表提供科目余额表、科目明细账、业财对账与关账检查；任务中心查看计划任务与批次运行日志。
        </p>
      </Panel>
    </PageShell>
  );
}

export default HomePage;
