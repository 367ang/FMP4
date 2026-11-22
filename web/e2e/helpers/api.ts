import {
  API_BASE,
  ADMIN_PASSWORD,
  ADMIN_USERNAME,
  UPSTREAM_CLIENT_ID,
  UPSTREAM_CLIENT_SECRET,
} from './env';

/**
 * 浏览器独立 API 客户端（journey 数据构造走真实 API，页面断言走真实渲染）。
 *
 * <p>两条认证通道：
 * <ul>
 *   <li>会话通道（登录 /api/v1/auth/login + CSRF cookie→header，驱动 accounting-batches /
 *       rollbacks / vouchers 等内部端点）；</li>
 *   <li>上游通道（HMAC-SHA256 签名头，签名串 clientId/timestamp/nonce/method/path/bodySha256
 *       换行拼接，见 HmacSignatureService），驱动 POST /api/v1/ingestion/{interfaceCode}/records。</li>
 * </ul>
 */
import crypto from 'node:crypto';

export interface ApiResponse {
  status: number;
  text: string;
}

type Method = 'GET' | 'POST' | 'PUT' | 'DELETE';

/** HMAC 上游签名推送：成功 202，校验失败 422（details.errors 一次性明细）。 */
export async function pushRecords(
  interfaceCode: string,
  payload: unknown,
  idempotencyKey: string,
): Promise<ApiResponse> {
  const requestPath = '/api/v1/ingestion/' + interfaceCode + '/records';
  const body = JSON.stringify(payload);
  const timestamp = String(Math.floor(Date.now() / 1000));
  const nonce = crypto.randomUUID();
  const bodySha256 = crypto.createHash('sha256').update(body, 'utf8').digest('hex');
  const signingPayload = [
    UPSTREAM_CLIENT_ID,
    timestamp,
    nonce,
    'POST',
    requestPath,
    bodySha256,
  ].join('\n');
  const signature = crypto
    .createHmac('sha256', UPSTREAM_CLIENT_SECRET)
    .update(signingPayload, 'utf8')
    .digest('hex');
  const res = await fetch(API_BASE + requestPath, {
    method: 'POST',
    headers: {
      'Content-Type': 'application/json',
      'X-Client-Id': UPSTREAM_CLIENT_ID,
      'X-Timestamp': timestamp,
      'X-Nonce': nonce,
      'X-Signature': signature,
      'Idempotency-Key': idempotencyKey,
    },
    body,
  });
  return { status: res.status, text: await res.text() };
}

/** 会话客户端：Cookie jar + CSRF 双提交（XSRF-TOKEN cookie → X-XSRF-TOKEN header）。 */
export class SessionApiClient {
  private readonly cookies = new Map<string, string>();

  async login(): Promise<void> {
    // 登录前先 GET 一次触发 XSRF-TOKEN cookie 下发（登录不豁免 CSRF）
    await this.request('GET', '/api/v1/auth/me');
    const res = await this.request('POST', '/api/v1/auth/login', {
      username: ADMIN_USERNAME,
      password: ADMIN_PASSWORD,
    });
    if (res.status !== 200) {
      throw new Error('登录失败：' + res.status + ' ' + res.text.slice(0, 200));
    }
  }

  async request(method: Method, path: string, body?: unknown): Promise<ApiResponse> {
    const headers: Record<string, string> = { 'Content-Type': 'application/json' };
    if (this.cookies.size > 0) {
      headers.Cookie = [...this.cookies.entries()].map(([k, v]) => k + '=' + v).join('; ');
    }
    const xsrf = this.cookies.get('XSRF-TOKEN');
    if (xsrf) headers['X-XSRF-TOKEN'] = decodeURIComponent(xsrf);
    const res = await fetch(API_BASE + path, {
      method,
      headers,
      body: body === undefined ? undefined : JSON.stringify(body),
    });
    for (const cookie of res.headers.getSetCookie?.() ?? []) {
      const pair = cookie.split(';')[0];
      const eq = pair.indexOf('=');
      this.cookies.set(pair.slice(0, eq), pair.slice(eq + 1));
    }
    return { status: res.status, text: await res.text() };
  }

  async json<T>(method: Method, path: string, body?: unknown): Promise<T> {
    const res = await this.request(method, path, body);
    if (res.status >= 400) {
      throw new Error(method + ' ' + path + ' 失败：' + res.status + ' ' + res.text.slice(0, 300));
    }
    return JSON.parse(res.text) as T;
  }
}

export interface TargetRecord {
  id: number;
  biz_no: string;
  accounting_status: string;
  accounting_date: string;
  remark?: string | null;
  reversal_status?: string | null;
  reversal_date?: string | null;
  batch_id?: number | null;
}

export interface AttemptRow {
  id: number;
  status: string;
  remark?: string | null;
  voucher_id?: number | null;
  batch_id?: number | null;
}

/** 创建执行批（202 + batchId）。 */
export async function createAccountingBatch(
  api: SessionApiClient,
  params: {
    accountingEventReleaseId: number;
    eventSourceReleaseId: number;
    eventId: number;
    accountingDateFrom: string;
    accountingDateTo: string;
    reversal: boolean;
    requestId: string;
  },
): Promise<number> {
  const res = await api.request('POST', '/api/v1/accounting-batches', {
    ...params,
    createdBy: ADMIN_USERNAME,
  });
  if (res.status !== 202) {
    throw new Error('创建执行批失败：' + res.status + ' ' + res.text.slice(0, 300));
  }
  return (JSON.parse(res.text) as { batchId: number }).batchId;
}

/** 轮询批次终态（SUCCEEDED/FAILED/INTERRUPTED，BatchStatus 状态机）。 */
export async function waitBatchFinal(
  api: SessionApiClient,
  batchId: number,
  timeoutMs = 120000,
): Promise<{ id: number; status: string }> {
  const deadline = Date.now() + timeoutMs;
  for (;;) {
    await new Promise((resolve) => setTimeout(resolve, 500));
    const res = await api.request('GET', '/api/v1/batch-jobs/' + batchId);
    if (res.status === 200) {
      const job = JSON.parse(res.text) as { id: number; status: string };
      if (['SUCCEEDED', 'FAILED', 'INTERRUPTED'].includes(job.status)) return job;
    }
    if (Date.now() > deadline) {
      throw new Error('批次 ' + batchId + ' 等待终态超时');
    }
  }
}

/** 按 bizNo 查询事件账务记录（取第一条）。 */
export async function findRecordByBizNo(
  api: SessionApiClient,
  eventId: number,
  bizNo: string,
  dateFrom: string,
  dateTo: string,
): Promise<TargetRecord | undefined> {
  const query = new URLSearchParams({ dateFrom, dateTo, bizNo, pageSize: '20' });
  const res = await api.request(
    'GET',
    '/api/v1/accounting-events/' + eventId + '/records?' + query.toString(),
  );
  if (res.status !== 200) return undefined;
  const list = (JSON.parse(res.text) as { list?: TargetRecord[] }).list ?? [];
  return list[0];
}

/** 轮询记录到达期望状态（超时返回当前状态供断言报错）。 */
export async function waitRecordStatus(
  api: SessionApiClient,
  eventId: number,
  bizNo: string,
  dateFrom: string,
  dateTo: string,
  expected: string[],
  timeoutMs = 90000,
): Promise<TargetRecord> {
  const deadline = Date.now() + timeoutMs;
  let record: TargetRecord | undefined;
  for (;;) {
    await new Promise((resolve) => setTimeout(resolve, 600));
    record = await findRecordByBizNo(api, eventId, bizNo, dateFrom, dateTo);
    if (record && expected.includes(record.accounting_status)) return record;
    if (Date.now() > deadline) {
      throw new Error(
        '记录 ' + bizNo + ' 等待状态 ' + expected.join('/') +
        ' 超时，当前：' + (record?.accounting_status ?? '不存在'),
      );
    }
  }
}

/** 轮询目标记录出现（接收 202 仅代表接口行受理，目标记录经 INGESTION_SYNC 异步落库）。 */
export async function waitForRecordExists(
  api: SessionApiClient,
  eventId: number,
  bizNo: string,
  dateFrom: string,
  dateTo: string,
  timeoutMs = 120000,
): Promise<TargetRecord> {
  const deadline = Date.now() + timeoutMs;
  for (;;) {
    const record = await findRecordByBizNo(api, eventId, bizNo, dateFrom, dateTo);
    if (record) return record;
    if (Date.now() > deadline) {
      throw new Error('目标记录 ' + bizNo + ' 等待落库超时（INGESTION_SYNC 未同步）');
    }
    await new Promise((resolve) => setTimeout(resolve, 1000));
  }
}

export interface VoucherRow {
  id: number;
  voucher_no: string;
  entry_kind: string;
  accounting_date: string;
  source_type: string;
}

/** 凭证列表查询（凭证号精确过滤）。 */
export async function listVouchersByNo(
  api: SessionApiClient,
  voucherNo: string,
  dateFrom: string,
  dateTo: string,
): Promise<VoucherRow[]> {
  const query = new URLSearchParams({ voucherNo, dateFrom, dateTo, pageSize: '20' });
  const res = await api.request('GET', '/api/v1/vouchers?' + query.toString());
  if (res.status !== 200) return [];
  return (JSON.parse(res.text) as { list?: VoucherRow[] }).list ?? [];
}
