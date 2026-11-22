/**
 * E2E 环境探活与共享前置（包 13 · ATS-1～4）。
 *
 * <p>运行前提：后端 Spring Boot 于 E2E_API_BASE_URL（默认 http://127.0.0.1:8080）可达，
 * 其依赖 PostgreSQL/Redis/Kafka 与前端 dev server（5173）。基础设施完整运行需 compose 栈
 * （docker compose -f deploy/docker/docker-compose.yml up）；后端不可达时全部 journey 显式 skip
 * （pnpm e2e 退出 0，skipped 合法）。
 *
 * <p>前置幂等（可重复执行，黄金样本口径）：
 * <ol>
 *   <li>POST /api/v1/accounting-config-packages/import 导入 P4 会计配置包
 *       （config/pay-order/accounting-config.json，contentHash 校验，已导入全 SKIPPED）；</li>
 *   <li>事件来源 ES-PAY-ORDER-P4 / ES-PAY-ORDER-CANCEL-P4 冻结生成选数快照
 *       （导入不冻结来源，执行批 eventSourceReleaseId 必需）；</li>
 *   <li>末级科目 1002 / 2202（分录常量科目，须 level 3 + FROZEN + 生效）；</li>
 *   <li>凭证表 VT_PAY_P4 须 FROZEN（手工凭证后端权威校验）——后端未交付凭证表冻结端点
 *       （P2-04 缺口，IT 夹具同口径直接 SQL 置位），psql 兜底失败则 ATS-4 skip。</li>
 * </ol>
 */
import fs from 'node:fs';
import path from 'node:path';
import { execFileSync } from 'node:child_process';

export const API_BASE = process.env.E2E_API_BASE_URL ?? 'http://127.0.0.1:8080';

/** 上游 HMAC 客户端（application.yml 开发默认凭据，生产经环境变量覆盖） */
export const UPSTREAM_CLIENT_ID = process.env.E2E_UPSTREAM_CLIENT_ID ?? 'demo-client';
export const UPSTREAM_CLIENT_SECRET =
  process.env.E2E_UPSTREAM_SECRET ?? 'demo-secret-key-do-not-log';

/** 登录用户（V4__iam_seed 内置演示用户） */
export const ADMIN_USERNAME = process.env.E2E_ADMIN_USERNAME ?? 'admin';
export const ADMIN_PASSWORD = process.env.E2E_ADMIN_PASSWORD ?? 'admin123';

/** P4 演示配置包黄金口径编码 */
export const POSITIVE_EVENT_CODE = 'EV-PAY-ORDER-P4';
export const REVERSE_EVENT_CODE = 'EV-PAY-ORDER-CANCEL-P4';
export const POSITIVE_SOURCE_CODE = 'ES-PAY-ORDER-P4';
export const REVERSE_SOURCE_CODE = 'ES-PAY-ORDER-CANCEL-P4';
export const VOUCHER_TEMPLATE_CODE = 'VT_PAY_P4';
/** 分录常量科目（accounting-config.json：借 1002 / 贷 2202） */
export const SUBJECT_DR = '1002';
export const SUBJECT_CR = '2202';

/** 数据规则归期常量（config/pay-order/data-rule.json：accounting_date=CONSTANT 2026-01-31）：
 *  模式一选数按 target_record.accounting_date BETWEEN 批次日期范围过滤 */
export const TARGET_ACCOUNTING_DATE_FROM = '2026-01-31';
export const TARGET_ACCOUNTING_DATE_TO = '2026-01-31';

export interface Environment {
  positiveEventId: number;
  positiveEventReleaseId: number;
  positiveSourceReleaseId: number;
  reverseEventId: number;
  reverseEventReleaseId: number;
  reverseSourceReleaseId: number;
  voucherTemplateId: number;
  voucherTemplateFrozen: boolean;
}

/** 后端健康探活（不可达时各 spec beforeAll 显式 skip）。 */
export async function backendHealthy(): Promise<boolean> {
  try {
    const res = await fetch(API_BASE + '/actuator/health', { signal: AbortSignal.timeout(5000) });
    if (!res.ok) return false;
    const body = (await res.json()) as { status?: string };
    return body.status === 'UP';
  } catch {
    return false;
  }
}

/** journey 独立数据前缀（bizNo 唯一，防重跑污染共享 dev 库）。 */
export function uniquePrefix(): string {
  const rand = Math.floor(Math.random() * 1296)
    .toString(36)
    .toUpperCase()
    .padStart(2, '0');
  return 'E2E' + Date.now().toString(36).toUpperCase() + rand;
}

export interface ReleaseRow {
  releaseId: number;
  configType: string;
  configId: number;
  versionNo: number;
}

export interface ApiLike {
  (method: 'GET' | 'POST' | 'PUT' | 'DELETE', path: string, body?: unknown): Promise<{
    status: number;
    text: string;
  }>;
}

function listBody(text: string): { list?: Array<Record<string, unknown>> } {
  try {
    return JSON.parse(text) as { list?: Array<Record<string, unknown>> };
  } catch {
    return {};
  }
}

/** 幂等冻结事件来源：无快照时 POST freeze，返回最新快照 releaseId。 */
async function ensureSourceRelease(api: ApiLike, sourceId: number): Promise<number> {
  const rel = await api('GET', '/api/v1/event-sources/' + sourceId + '/releases');
  const rows = (JSON.parse(rel.text) as ReleaseRow[]) ?? [];
  if (rows.length > 0) return rows[0].releaseId;
  const frozen = await api('POST', '/api/v1/event-sources/' + sourceId + '/freeze', { operator: ADMIN_USERNAME });
  if (frozen.status !== 200) {
    throw new Error('事件来源 ' + sourceId + ' 冻结失败：' + frozen.status + ' ' + frozen.text.slice(0, 200));
  }
  return (JSON.parse(frozen.text) as ReleaseRow).releaseId;
}

interface SubjectRow {
  id: number;
  code: string;
  level: number;
  status: string;
  parentId: number | null;
  rowVersion: number;
}

async function createSubject(
  api: ApiLike,
  codeSegment: string,
  name: string,
  parentId: number | null,
  level: number,
  attribute: string,
  direction: string,
  idempotencyKey: string,
): Promise<number | null> {
  const res = await api('POST', '/api/v1/subjects', {
    parentId,
    code: codeSegment,
    name,
    nameEn: null,
    level,
    attribute,
    balanceDirection: direction,
    currency: 'CNY',
    effectiveFrom: '2026-01-01',
    effectiveTo: null,
    remark: 'P4 ATS e2e 演示科目',
    requestId: 'e2e-subject-' + idempotencyKey,
  });
  if (res.status === 201) return (JSON.parse(res.text) as { id: number }).id;
  // 编码/名称冲突（共享 dev 库残留）：调用方按层级复用或放弃
  return null;
}

async function freezeSubject(api: ApiLike, id: number, fullCode: string): Promise<void> {
  const page = await api('GET', '/api/v1/subjects?code=' + encodeURIComponent(fullCode) + '&pageSize=50');
  const rows = (listBody(page.text).list ?? []) as unknown as SubjectRow[];
  const mine = rows.find((row) => row.id === id);
  const res = await api('PUT', '/api/v1/subjects/' + id + '/freeze', { rowVersion: mine?.rowVersion ?? 0 });
  if (res.status !== 200) {
    throw new Error('科目 ' + fullCode + ' 冻结失败：' + res.status + ' ' + res.text.slice(0, 200));
  }
}

/** 幂等构建末级科目链（完整编码 = 父编码 + 末段），叶子冻结；不可构建时抛错（journey skip）。 */
async function ensureSubject(
  api: ApiLike,
  fullCode: string,
  name: string,
  attribute: string,
  direction: string,
): Promise<void> {
  const page = await api('GET', '/api/v1/subjects?code=' + encodeURIComponent(fullCode) + '&pageSize=50');
  const rows = (listBody(page.text).list ?? []) as unknown as SubjectRow[];
  const leaf = rows.find((row) => row.code === fullCode && row.level === 3);
  if (leaf && leaf.status === 'FROZEN') return;
  if (leaf) {
    throw new Error('科目 ' + fullCode + ' 已存在但非 FROZEN（level=' + leaf.level + ', status=' + leaf.status + '）——无法构建末级科目');
  }
  const parentFull = fullCode.slice(0, -1);
  const parentRows = rows.filter((row) => row.code === parentFull);
  const parent = parentRows.find((row) => row.level === 2);
  let parentId: number;
  if (parent) {
    parentId = parent.id;
  } else {
    const midId = await createSubject(
      api,
      parentFull,
      'P4 ATS e2e 中类（' + fullCode + '）',
      null,
      2,
      attribute,
      direction,
      'mid-' + parentFull + '-' + name,
    );
    if (midId === null) {
      throw new Error('科目 ' + parentFull + ' 编码被占用且不可复用，无法构建末级科目 ' + fullCode);
    }
    parentId = midId;
  }
  const leafId = await createSubject(
    api,
    fullCode.slice(-1),
    name,
    parentId,
    3,
    attribute,
    direction,
    'leaf-' + fullCode + '-' + name,
  );
  if (leafId === null) throw new Error('科目 ' + fullCode + ' 创建冲突，无法冻结末级科目');
  await freezeSubject(api, leafId, fullCode);
}

/**
 * 凭证表冻结兜底：后端未交付冻结端点（P2-04），与 IT 夹具同口径经 psql 置 FROZEN。
 * 失败返回 false（ATS-4 skip，不阻塞其余 journey）。
 */
function freezeVoucherTemplateViaSql(code: string): boolean {
  try {
    const dbUrl = process.env.E2E_DB_URL ?? 'jdbc:postgresql://127.0.0.1:5432/fmp_dev';
    const match = /jdbc:postgresql:\/\/([^/:]+):(\d+)\/([^?]+)/.exec(dbUrl);
    if (!match) return false;
    const host = match[1];
    const port = match[2];
    const database = match[3];
    const user = process.env.E2E_DB_USERNAME ?? 'a367';
    const sql =
      "UPDATE voucher_template SET status='FROZEN' WHERE code='" + code + "' AND status='DRAFT' RETURNING code";
    execFileSync(
      'psql',
      ['-h', host, '-p', port, '-U', user, '-d', database, '-v', 'ON_ERROR_STOP=1', '-Atc', sql],
      { stdio: 'pipe', timeout: 15000 },
    );
    return true;
  } catch {
    return false;
  }
}

/**
 * 幂等构建 P4 黄金口径环境（配置包导入 → 事件/来源快照 → 科目 → 凭证表冻结态）。
 * 返回 voucherTemplateFrozen=false 时 ATS-4 应显式 skip。
 */
export async function ensureEnvironment(api: ApiLike): Promise<Environment> {
  // 1) P4 会计配置包导入（幂等锚点 = EV-PAY-ORDER-P4）
  const packagePath =
    process.env.E2E_CONFIG_PACKAGE_PATH ??
    path.resolve(process.cwd(), '../config/pay-order/accounting-config.json');
  const packageBody = fs.readFileSync(packagePath, 'utf8');
  const imported = await api('POST', '/api/v1/accounting-config-packages/import', JSON.parse(packageBody));
  if (imported.status !== 201) {
    throw new Error('P4 会计配置包导入失败：' + imported.status + ' ' + imported.text.slice(0, 300));
  }

  // 2) 事件与来源快照定位
  const events = await api('GET', '/api/v1/accounting-events?pageSize=200');
  const eventList = (listBody(events.text).list ?? []) as unknown as Array<{ id: number; code: string }>;
  const positive = eventList.find((e) => e.code === POSITIVE_EVENT_CODE);
  const reverse = eventList.find((e) => e.code === REVERSE_EVENT_CODE);
  if (!positive || !reverse) {
    throw new Error('会计事件缺失：' + POSITIVE_EVENT_CODE + ' / ' + REVERSE_EVENT_CODE);
  }
  const positiveRel = await api('GET', '/api/v1/accounting-events/' + positive.id + '/releases');
  const positiveReleases = (JSON.parse(positiveRel.text) as ReleaseRow[]) ?? [];
  const reverseRel = await api('GET', '/api/v1/accounting-events/' + reverse.id + '/releases');
  const reverseReleases = (JSON.parse(reverseRel.text) as ReleaseRow[]) ?? [];
  if (positiveReleases.length === 0 || reverseReleases.length === 0) {
    throw new Error('会计事件级冻结快照缺失（配置包导入异常）');
  }

  const sources = await api('GET', '/api/v1/event-sources?pageSize=200');
  const sourceList = (listBody(sources.text).list ?? []) as unknown as Array<{ id: number; code: string }>;
  const positiveSource = sourceList.find((s) => s.code === POSITIVE_SOURCE_CODE);
  const reverseSource = sourceList.find((s) => s.code === REVERSE_SOURCE_CODE);
  if (!positiveSource || !reverseSource) {
    throw new Error('事件来源缺失：' + POSITIVE_SOURCE_CODE + ' / ' + REVERSE_SOURCE_CODE);
  }
  const positiveSourceReleaseId = await ensureSourceRelease(api, positiveSource.id);
  const reverseSourceReleaseId = await ensureSourceRelease(api, reverseSource.id);

  // 3) 末级科目（借 1002 / 贷 2202）
  await ensureSubject(api, SUBJECT_DR, '银行存款（P4 ATS e2e）', 'ASSET', 'DEBIT');
  await ensureSubject(api, SUBJECT_CR, '应付款项（P4 ATS e2e）', 'LIABILITY', 'CREDIT');

  // 4) 凭证表（须 FROZEN 才可手工录入）
  const templates = await api('GET', '/api/v1/voucher-templates?code=' + VOUCHER_TEMPLATE_CODE);
  const templateList = (listBody(templates.text).list ?? []) as unknown as Array<{
    id: number;
    code: string;
    status: string;
  }>;
  const template = templateList.find((t) => t.code === VOUCHER_TEMPLATE_CODE);
  if (!template) throw new Error('凭证表缺失：' + VOUCHER_TEMPLATE_CODE);
  let voucherTemplateFrozen = template.status === 'FROZEN';
  if (!voucherTemplateFrozen) {
    voucherTemplateFrozen = freezeVoucherTemplateViaSql(VOUCHER_TEMPLATE_CODE);
  }

  return {
    positiveEventId: positive.id,
    positiveEventReleaseId: positiveReleases[0].releaseId,
    positiveSourceReleaseId,
    reverseEventId: reverse.id,
    reverseEventReleaseId: reverseReleases[0].releaseId,
    reverseSourceReleaseId,
    voucherTemplateId: template.id,
    voucherTemplateFrozen,
  };
}
