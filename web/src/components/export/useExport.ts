import { useCallback, useState } from 'react';

import { ApiError } from '../../api/client';
import { requestDownload } from '../../api/download';

/**
 * 统一导出下载钩子（P5-02/N5）：触发导出并维护 exporting 与错误状态。
 * 失败时 error 为统一错误体异常（code/message/details/traceId），
 * 供页面直接用 ErrorAlert 展示 traceId；成功时返回 true 且不置错误。
 */
export interface UseExportResult {
  /** 导出请求进行中（工具条据此禁用/加载导出按钮） */
  exporting: boolean;
  /** 最近一次失败的统一错误体异常；成功与进行中为 null */
  error: ApiError | null;
  /** 触发导出：成功返回 true；失败写入 error 并返回 false（不向调用方抛异常） */
  exportFile: (path: string, fallbackName: string) => Promise<boolean>;
  /** 清空错误（如页面关闭错误提示时） */
  clearError: () => void;
}

export function useExport(): UseExportResult {
  const [exporting, setExporting] = useState(false);
  const [error, setError] = useState<ApiError | null>(null);

  const exportFile = useCallback(async (path: string, fallbackName: string) => {
    setExporting(true);
    setError(null);
    try {
      const result = await requestDownload(path, fallbackName);
      if (!result.ok) {
        setError(result.error);
        return false;
      }
      return true;
    } catch (cause) {
      // 网络中断等非统一错误体异常：包装后暴露，页面仍可展示并可重试
      // （错误码沿用全库对非 ApiError 异常的既有兜底码）
      const message = cause instanceof Error ? cause.message : '导出失败，请稍后重试';
      setError(new ApiError(0, { code: 'COMMON_INTERNAL_ERROR', message }));
      return false;
    } finally {
      setExporting(false);
    }
  }, []);

  const clearError = useCallback(() => setError(null), []);

  return { exporting, error, exportFile, clearError };
}
