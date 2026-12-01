import { act, renderHook, waitFor } from '@testing-library/react';
import { afterEach, describe, expect, it, vi } from 'vitest';

import { useExport } from './useExport';

describe('useExport', () => {
  afterEach(() => {
    vi.unstubAllGlobals();
    vi.restoreAllMocks();
  });

  it('导出成功：exporting 状态流转，error 为 null，返回 true', async () => {
    vi.stubGlobal(
      'fetch',
      vi.fn().mockResolvedValue(new Response(new Blob(['x']), { headers: { 'Content-Type': 'application/octet-stream' } })),
    );
    const clickSpy = vi.spyOn(HTMLAnchorElement.prototype, 'click').mockImplementation(() => {});
    (URL as unknown as Record<string, unknown>).createObjectURL = vi.fn(() => 'blob:mock');
    (URL as unknown as Record<string, unknown>).revokeObjectURL = vi.fn();

    const { result } = renderHook(() => useExport());

    let ok: boolean | undefined;
    act(() => {
      result.current.exportFile('/api/v1/exports', '导出.xlsx').then((r) => {
        ok = r;
      });
    });
    // 进行中：exporting=true、无错误
    await waitFor(() => expect(result.current.exporting).toBe(true));
    await waitFor(() => expect(ok).toBe(true));
    expect(result.current.exporting).toBe(false);
    expect(result.current.error).toBeNull();
    expect(clickSpy).toHaveBeenCalledTimes(1);
  });

  it('JSON 统一错误体：暴露 code/message/traceId 供 ErrorAlert 展示，返回 false', async () => {
    vi.stubGlobal(
      'fetch',
      vi.fn().mockResolvedValue(
        new Response(JSON.stringify({ code: 'EXPORT_ROW_LIMIT', message: '导出行数超限', traceId: 'trace-9' }), {
          status: 422,
          headers: { 'Content-Type': 'application/json' },
        }),
      ),
    );

    const { result } = renderHook(() => useExport());

    let ok: boolean | undefined;
    await act(async () => {
      ok = await result.current.exportFile('/api/v1/exports', '导出.xlsx');
    });

    expect(ok).toBe(false);
    expect(result.current.exporting).toBe(false);
    expect(result.current.error).not.toBeNull();
    expect(result.current.error?.code).toBe('EXPORT_ROW_LIMIT');
    expect(result.current.error?.message).toBe('导出行数超限');
    expect(result.current.error?.traceId).toBe('trace-9');

    // clearError 可清空
    act(() => {
      result.current.clearError();
    });
    expect(result.current.error).toBeNull();
  });

  it('网络异常（fetch 抛错）不向外抛，包装为错误状态', async () => {
    vi.stubGlobal('fetch', vi.fn().mockRejectedValue(new TypeError('Failed to fetch')));

    const { result } = renderHook(() => useExport());

    let ok: boolean | undefined;
    await act(async () => {
      ok = await result.current.exportFile('/api/v1/exports', '导出.xlsx');
    });

    expect(ok).toBe(false);
    expect(result.current.error?.code).toBe('COMMON_INTERNAL_ERROR');
    expect(result.current.exporting).toBe(false);
  });
});
