import { afterEach, describe, expect, it, vi } from 'vitest';

import { parseFilenameFromDisposition, requestDownload } from './download';

describe('parseFilenameFromDisposition', () => {
  it('解析普通带引号 filename', () => {
    expect(parseFilenameFromDisposition('attachment; filename="export.xlsx"')).toBe('export.xlsx');
  });

  it('解析无引号 filename', () => {
    expect(parseFilenameFromDisposition('attachment; filename=export.xlsx')).toBe('export.xlsx');
  });

  it('解析 RFC 5987 filename*=UTF-8\'\' 百分号编码文件名', () => {
    // 余额表.xlsx
    const header = "attachment; filename*=UTF-8''%E4%BD%99%E9%A2%9D%E8%A1%A8.xlsx";
    expect(parseFilenameFromDisposition(header)).toBe('余额表.xlsx');
  });

  it('filename* 与 filename 并存时优先 filename*', () => {
    const header = "attachment; filename=\"fallback.xlsx\"; filename*=UTF-8''%E4%BD%99%E9%A2%9D%E8%A1%A8.xlsx";
    expect(parseFilenameFromDisposition(header)).toBe('余额表.xlsx');
  });

  it('缺失或非法时返回 null', () => {
    expect(parseFilenameFromDisposition(null)).toBeNull();
    expect(parseFilenameFromDisposition(undefined)).toBeNull();
    expect(parseFilenameFromDisposition('attachment')).toBeNull();
  });
});

describe('requestDownload', () => {
  afterEach(() => {
    vi.unstubAllGlobals();
    vi.restoreAllMocks();
    delete (URL as unknown as Record<string, unknown>).createObjectURL;
    delete (URL as unknown as Record<string, unknown>).revokeObjectURL;
  });

  function stubObjectUrl() {
    const revoked: string[] = [];
    // jsdom 环境下 URL.createObjectURL/revokeObjectURL 未实现，直接打桩
    const createObjectURL = vi.fn(() => 'blob:mock');
    const revokeObjectURL = vi.fn((url: string) => revoked.push(url));
    (URL as unknown as Record<string, unknown>).createObjectURL = createObjectURL;
    (URL as unknown as Record<string, unknown>).revokeObjectURL = revokeObjectURL;
    return { createObjectURL, revokeObjectURL, revoked };
  }

  it('blob 响应保存文件：fetch 参数正确、文件名取 Content-Disposition、ObjectURL 回收', async () => {
    const { createObjectURL, revoked } = stubObjectUrl();
    const clickSpy = vi.spyOn(HTMLAnchorElement.prototype, 'click').mockImplementation(() => {});
    const blob = new Blob(['xlsx-bytes'], {
      type: 'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet',
    });
    const fetchMock = vi.fn().mockResolvedValue(
      new Response(blob, {
        headers: {
          'Content-Type': 'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet',
          'Content-Disposition': "attachment; filename*=UTF-8''%E4%BD%99%E9%A2%9D%E8%A1%A8.xlsx",
        },
      }),
    );
    vi.stubGlobal('fetch', fetchMock);

    const result = await requestDownload('/api/v1/exports', '导出.xlsx');

    expect(result).toEqual({ ok: true, fileName: '余额表.xlsx' });
    expect(fetchMock).toHaveBeenCalledWith(
      'http://localhost:3000/api/v1/exports',
      expect.objectContaining({ method: 'GET', credentials: 'same-origin' }),
    );
    expect(clickSpy).toHaveBeenCalledTimes(1);
    expect(createObjectURL).toHaveBeenCalledTimes(1);
    expect(revoked).toEqual(['blob:mock']);
  });

  it('无 Content-Disposition 时使用调用方兜底文件名', async () => {
    stubObjectUrl();
    vi.spyOn(HTMLAnchorElement.prototype, 'click').mockImplementation(() => {});
    vi.stubGlobal(
      'fetch',
      vi.fn().mockResolvedValue(new Response(new Blob(['x']), { headers: { 'Content-Type': 'application/octet-stream' } })),
    );

    const result = await requestDownload('/api/v1/exports', '科目余额表.xlsx');

    expect(result).toEqual({ ok: true, fileName: '科目余额表.xlsx' });
  });

  it('JSON 统一错误体分流：不触发下载，暴露 code/message/traceId', async () => {
    const clickSpy = vi.spyOn(HTMLAnchorElement.prototype, 'click').mockImplementation(() => {});
    vi.stubGlobal(
      'fetch',
      vi.fn().mockResolvedValue(
        new Response(JSON.stringify({ code: 'EXPORT_ROW_LIMIT', message: '导出行数超限', traceId: 'trace-1' }), {
          status: 422,
          headers: { 'Content-Type': 'application/json' },
        }),
      ),
    );

    const result = await requestDownload('/api/v1/exports', '导出.xlsx');

    expect(result.ok).toBe(false);
    if (!result.ok) {
      expect(result.error.status).toBe(422);
      expect(result.error.code).toBe('EXPORT_ROW_LIMIT');
      expect(result.error.message).toBe('导出行数超限');
      expect(result.error.traceId).toBe('trace-1');
    }
    expect(clickSpy).not.toHaveBeenCalled();
  });

  it('非 2xx 且响应体非统一错误体时构造最小错误', async () => {
    vi.stubGlobal(
      'fetch',
      vi.fn().mockResolvedValue(new Response('gateway timeout', { status: 504 })),
    );

    const result = await requestDownload('/api/v1/exports', '导出.xlsx');

    expect(result.ok).toBe(false);
    if (!result.ok) {
      expect(result.error.status).toBe(504);
      expect(result.error.code).toBe('COMMON_INTERNAL_ERROR');
    }
  });
});
