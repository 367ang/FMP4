/**
 * 任务中心两页共用的小工具（P5-10）：
 * 任务类型选项（无列表端点，取已注册 BatchHandler 的静态清单）、时间展示、
 * 表单轻量校验（Cron/参数 JSON，后端为准）与 ApiError 归一化。
 */
import { ApiError } from '@/api/client';
import dayjs from 'dayjs';

/** 任务类型候选（须有已注册 BatchHandler；P5-11 新增任务类型后在此补齐） */
export const JOB_TYPE_OPTIONS = [
  { value: 'INGESTION_SYNC', label: '接口同步（INGESTION_SYNC）' },
  { value: 'ACCOUNTING_GENERATION', label: '账务生成（ACCOUNTING_GENERATION）' },
  { value: 'ACCOUNTING_ROLLBACK', label: '执行回滚（ACCOUNTING_ROLLBACK）' },
];

/** ISO 8601 时间戳 → yyyy-MM-dd HH:mm 展示；空值显示 — */
export function formatDateTime(value?: string | null): string {
  if (!value) return '—';
  const formatted = dayjs(value).format('YYYY-MM-DD HH:mm');
  return Number.isNaN(dayjs(value).valueOf()) ? String(value) : formatted;
}

/**
 * Cron 轻量校验（Spring 6 字段格式：秒 分 时 日 月 周）。
 * 仅拦明显格式错误（字段数不为 6）；表达式语义以后端 JOB_CRON_INVALID 校验为准。
 */
export function validateCronFormat(value?: string): string | null {
  const trimmed = value?.trim();
  if (!trimmed) return '请输入 Cron 表达式';
  if (trimmed.split(/\s+/).length !== 6) {
    return 'Cron 须为 Spring 6 字段格式（秒 分 时 日 月 周），如 0 0 1 * * *';
  }
  return null;
}

/** 批次参数 JSON 文本校验：空为合法（可空）；非空须可被 JSON.parse */
export function validateParamsJson(value?: string): string | null {
  const trimmed = value?.trim();
  if (!trimmed) return null;
  try {
    JSON.parse(trimmed);
    return null;
  } catch {
    return '参数须为合法 JSON 文本，如 {"dateFrom":"TODAY"}';
  }
}

/** 归一化为 ApiError：保留统一错误体 code/details/traceId，普通 Error 包装为内部错误 */
export function toApiError(error: unknown): ApiError {
  if (error instanceof ApiError) {
    return error;
  }
  return new ApiError(0, {
    code: 'COMMON_INTERNAL_ERROR',
    message: error instanceof Error ? error.message : String(error),
  });
}
