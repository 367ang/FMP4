/**
 * 全局状态字典（设计规范 §7）：StatusTag 的唯一数据来源。
 *
 * 语义 × 概要设计已定稿编码：
 * - 配置态：masterdata / rule（schema：DRAFT/FROZEN/DISABLED）；
 * - 账务态：accounting_status 一期状态集（概要设计 §6.2：NEW/NO_POSTING/GENERATED/GENERATED_ERROR/REV_GENERATED）；
 * - 批次态：batch_job（概要设计 §8）。
 *
 * 红线（§7）：已红冲/已回滚/已停用等非错误态用中性灰（muted），红色只表达「需要关注」。
 * 颜色语义收敛为五档 tone，具体色值由 `styles/skin.css` 的 `.fmp4-badge--*` 承载。
 */
export type StatusTone = 'success' | 'warning' | 'danger' | 'info' | 'muted';

export interface StatusMeta {
  /** 展示文案 */
  label: string;
  /** 语义色档；缺省为 muted（中性灰） */
  tone?: StatusTone;
}

export const STATUS_DICTIONARY: Record<string, StatusMeta> = {
  // —— 配置态 ——
  DRAFT: { label: '草稿' },
  FROZEN: { label: '已冻结', tone: 'info' },
  DISABLED: { label: '已停用', tone: 'muted' },
  // —— 科目管理（subject）：业务口径称正常，冻结态用警示色（截图标示）——
  'subject:DRAFT': { label: '正常', tone: 'success' },
  'subject:FROZEN': { label: '已冻结', tone: 'warning' },
  // —— 账务态（accounting_status）——
  NEW: { label: '待生成', tone: 'muted' },
  NO_POSTING: { label: '无需记账', tone: 'muted' },
  GENERATED: { label: '已记账', tone: 'success' },
  GENERATED_ERROR: { label: '生成失败', tone: 'danger' },
  REV_GENERATED: { label: '已红冲', tone: 'muted' },
  // —— 批次态（batch_job）——
  PENDING: { label: '等待执行', tone: 'muted' },
  RUNNING: { label: '进行中', tone: 'info' },
  SUCCEEDED: { label: '已成功', tone: 'success' },
  PARTIAL_FAILED: { label: '部分失败', tone: 'danger' },
  FAILED: { label: '失败', tone: 'danger' },
  INTERRUPTED: { label: '已中断', tone: 'warning' },
  // —— 批次明细态（batch_item.status，P5-09b）：跳过为中性灰（幂等命中，非错误）——
  SKIPPED: { label: '已跳过', tone: 'muted' },
  // —— 计划任务启停（scheduled_job.enabled，P5-10）：停用为中性灰（非错误态）——
  ENABLED: { label: '启用', tone: 'success' },
  // —— 运行记录状态（job_run.status，P5-10）：编码与批次态一致，复用上方 ——
  // —— 接入批次/接口行状态（ingest_request.status / interface_line.status，P3-W4-09）——
  RECEIVED: { label: '已接收', tone: 'muted' },
  VALIDATED: { label: '已校验', tone: 'info' },
  REJECTED: { label: '已拒绝', tone: 'danger' },
  SYNCED: { label: '已同步', tone: 'success' },
  SYNC_FAILED: { label: '同步失败', tone: 'danger' },
  // —— 复核态（review_status，仅手工凭证走复核流）——
  'review:NOT_REQUIRED': { label: '无需复核', tone: 'muted' },
  'review:PENDING': { label: '待复核', tone: 'warning' },
  'review:APPROVED': { label: '已复核', tone: 'success' },
  'review:REJECTED': { label: '已驳回', tone: 'danger' },
  // —— 生效态（effective_status）——
  INACTIVE: { label: '未生效', tone: 'muted' },
  EFFECTIVE: { label: '已生效', tone: 'success' },
  ROLLED_BACK: { label: '已回滚', tone: 'muted' },
  // —— 冲销状态（reversal_status）：红冲/回滚用中性灰（§7 非错误态不着红）——
  'reversal:NONE': { label: '—', tone: 'muted' },
  'reversal:REVERSED': { label: '已红冲', tone: 'muted' },
  // —— 凭证种类 / 来源 ——
  NORMAL: { label: '普通', tone: 'muted' },
  REVERSAL: { label: '红冲凭证', tone: 'muted' },
  SYSTEM: { label: '系统凭证', tone: 'muted' },
  MANUAL: { label: '手工凭证', tone: 'muted' },
  // —— 关账检查（close_check_run.status，P5-14）：检查结论语义，非批次执行状态（批次态复用上方）——
  CHECK_PASSED: { label: '检查通过', tone: 'success' },
  HAS_EXCEPTIONS: { label: '存在异常', tone: 'danger' },
  // —— 关账检查逐项状态（close_check_item.status，P5-14）——
  PASSED: { label: '通过', tone: 'success' },
  EXCEPTION: { label: '异常', tone: 'danger' },
};
