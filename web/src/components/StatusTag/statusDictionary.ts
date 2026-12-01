/**
 * 全局状态字典（设计规范 §7）：StatusTag 的唯一数据来源。
 *
 * 语义 × 概要设计已定稿编码：
 * - 配置态：masterdata / rule（schema：DRAFT/FROZEN/DISABLED）；
 * - 账务态：accounting_status 一期状态集（概要设计 §6.2：NEW/NO_POSTING/GENERATED/GENERATED_ERROR/REV_GENERATED）；
 * - 批次态：batch_job（概要设计 §8）。
 * 「已复核/待复核/已回滚」等编码待 P4/P5 契约定稿后在此补齐。
 *
 * 红线（§7）：已红冲/已停用等非错误态用中性灰，红色只表达「需要关注」。
 */
export interface StatusMeta {
  /** 展示文案 */
  label: string;
  /** AntD Tag 语义预设色（success / warning / error / processing / default） */
  color?: string;
}

export const STATUS_DICTIONARY: Record<string, StatusMeta> = {
  // —— 配置态 ——
  DRAFT: { label: '草稿' },
  FROZEN: { label: '已冻结', color: 'processing' },
  DISABLED: { label: '已停用', color: 'default' },
  // —— 账务态（accounting_status）——
  NEW: { label: '待生成', color: 'default' },
  NO_POSTING: { label: '无需记账', color: 'default' },
  GENERATED: { label: '已记账', color: 'success' },
  GENERATED_ERROR: { label: '生成失败', color: 'error' },
  REV_GENERATED: { label: '已红冲', color: 'default' },
  // —— 批次态（batch_job）——
  PENDING: { label: '等待执行', color: 'default' },
  RUNNING: { label: '进行中', color: 'processing' },
  SUCCEEDED: { label: '已成功', color: 'success' },
  PARTIAL_FAILED: { label: '部分失败', color: 'error' },
  FAILED: { label: '失败', color: 'error' },
  INTERRUPTED: { label: '已中断', color: 'warning' },
  // —— 批次明细态（batch_item.status，P5-09b）：跳过为中性灰（幂等命中，非错误）——
  SKIPPED: { label: '已跳过', color: 'default' },
  // —— 计划任务启停（scheduled_job.enabled，P5-10）：停用为中性灰（非错误态）——
  ENABLED: { label: '启用', color: 'success' },
  // —— 运行记录状态（job_run.status，P5-10）：编码与批次态一致，复用上方 ——
  // —— 接入批次/接口行状态（ingest_request.status / interface_line.status，P3-W4-09）——
  RECEIVED: { label: '已接收', color: 'default' },
  VALIDATED: { label: '已校验', color: 'processing' },
  REJECTED: { label: '已拒绝', color: 'error' },
  SYNCED: { label: '已同步', color: 'success' },
  SYNC_FAILED: { label: '同步失败', color: 'error' },
  // —— 复核态（review_status，仅手工凭证走复核流）——
  'review:NOT_REQUIRED': { label: '无需复核' },
  'review:PENDING': { label: '待复核', color: 'warning' },
  'review:APPROVED': { label: '已复核', color: 'success' },
  'review:REJECTED': { label: '已驳回', color: 'error' },
  // —— 生效态（effective_status）——
  INACTIVE: { label: '未生效' },
  EFFECTIVE: { label: '已生效', color: 'success' },
  ROLLED_BACK: { label: '已回滚', color: 'default' },
  // —— 冲销状态（reversal_status）：红冲/回滚用中性灰（§7 非错误态不着红）——
  'reversal:NONE': { label: '—' },
  'reversal:REVERSED': { label: '已红冲' },
  // —— 凭证种类 / 来源 ——
  NORMAL: { label: '普通' },
  REVERSAL: { label: '红冲凭证' },
  SYSTEM: { label: '系统凭证' },
  MANUAL: { label: '手工凭证' },
  // —— 关账检查（close_check_run.status，P5-14）：检查结论语义，非批次执行状态（批次态复用上方）——
  CHECK_PASSED: { label: '检查通过', color: 'success' },
  HAS_EXCEPTIONS: { label: '存在异常', color: 'error' },
  // —— 关账检查逐项状态（close_check_item.status，P5-14，平键照批次明细态风格）：
  //     阻断异常红、提示项在页面按 advisory 计数渲染中性灰 ——
  PASSED: { label: '通过', color: 'success' },
  EXCEPTION: { label: '异常', color: 'error' },
};
