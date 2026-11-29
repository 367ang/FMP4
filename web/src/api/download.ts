/**
 * 统一导出下载（P5-02）：httpClient 对所有响应做 JSON.parse，不能承载文件下载；
 * 本模块直接用 fetch 请求导出端点，按响应 Content-Type 分流——
 * JSON 即统一错误体（供页面用 ErrorAlert 展示 traceId），否则保存为文件。
 * GET 请求不携带 CSRF 头（CSRF cookie 机制见 ./csrf.ts，写请求才需要）。
 */
import { ApiError, type ErrorResponse } from './client';

/** 下载结果：成功带回解析出的文件名；失败带回统一错误体异常 */
export type DownloadResult =
  | { ok: true; fileName: string }
  | { ok: false; error: ApiError };

/**
 * 从 Content-Disposition 解析文件名：
 * 优先 RFC 5987 的 {@code filename*=UTF-8''...}（百分号编码），否则取普通
 * {@code filename="..."}（去掉引号）；两者都缺失返回 null（调用方使用兜底名）。
 */
export function parseFilenameFromDisposition(header: string | null | undefined): string | null {
  if (!header) return null;
  const ext = /filename\*\s*=\s*([^;]+)/i.exec(header);
  if (ext) {
    // charset'lang'percent-encoded 三段结构（RFC 5987）
    const parts = ext[1].split("'");
    if (parts.length === 3 && parts[2]) {
      try {
        const decoded = decodeURIComponent(parts[2]);
        if (decoded) return decoded;
      } catch {
        // 编码非法时回退普通 filename
      }
    }
  }
  const plain = /filename\s*=\s*("((?:[^"\\]|\\.)*)"|[^;\s]+)/i.exec(header);
  if (plain) {
    const raw = plain[2] !== undefined ? plain[2] : (plain[1] ?? '').trim();
    const value = raw.replaceAll('\\"', '"').trim();
    return value || null;
  }
  return null;
}

function toApiError(status: number, body: unknown): ApiError {
  // 统一错误体；后端兜底结构不完整时构造最小错误（与 client.ts parse 口径一致）
  const errorBody: ErrorResponse =
    body && typeof body === 'object' && 'code' in body
      ? (body as ErrorResponse)
      : { code: 'COMMON_INTERNAL_ERROR', message: `导出失败（HTTP ${status}）` };
  return new ApiError(status, errorBody);
}

/**
 * 请求导出端点并触发浏览器下载。
 * - JSON 响应（含非 2xx）解析统一错误体，返回 { ok: false, error }；
 * - 其余按 blob 保存：文件名取 Content-Disposition（含 filename*），缺失用 fallbackName；
 *   创建 ObjectURL 触发下载后立即回收。
 */
export async function requestDownload(
  path: string,
  fallbackName: string,
  signal?: AbortSignal,
): Promise<DownloadResult> {
  const base = import.meta.env.VITE_API_BASE_URL ?? '';
  const url = new URL(base + path, window.location.origin).toString();
  const response = await fetch(url, {
    method: 'GET',
    credentials: 'same-origin',
    signal,
  });

  const contentType = response.headers.get('Content-Type') ?? '';
  if (!response.ok || contentType.includes('application/json')) {
    const text = await response.text();
    let body: unknown;
    try {
      body = text ? JSON.parse(text) : undefined;
    } catch {
      body = undefined;
    }
    return { ok: false, error: toApiError(response.status, body) };
  }

  const blob = await response.blob();
  const fileName =
    parseFilenameFromDisposition(response.headers.get('Content-Disposition')) ?? fallbackName;
  const objectUrl = URL.createObjectURL(blob);
  const anchor = document.createElement('a');
  anchor.href = objectUrl;
  anchor.download = fileName;
  document.body.appendChild(anchor);
  anchor.click();
  anchor.remove();
  URL.revokeObjectURL(objectUrl);
  return { ok: true, fileName };
}
