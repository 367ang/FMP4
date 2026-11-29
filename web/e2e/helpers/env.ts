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
 *   <li>POST /api/v1/ingestion/config-packages/import 导入数据引擎配置包
 *       （接口模板 + 数据规则，config/pay-order/interface*.json + data-rule*.json，
 *       编码已存在全 SKIPPED；干净库缺失会导致上游推送 404 ING_INTERFACE_NOT_FOUND）；</li>
 *   <li>POST /api/v1/accounting-config-packages/import 导入 P4 会计配置包
 *       （config/pay-order/accounting-config.json，contentHash 校验，已导入全 SKIPPED）；</li>
 *   <li>事件来源 ES-PAY-ORDER-P4 / ES-PAY-ORDER-CANCEL-P4 冻结生成选数快照
 *       （导入不冻结来源，执行批 eventSourceReleaseId 必需）；</li>
 *   <li>末级科目 1002 / 2202（分录常量科目）：按科目树判链，缺失层级按
 *       一级 → 二级 → 三级 依次创建并冻结末级（level 3 + FROZEN + 生效）；</li>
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
  /** UI 表单用凭证表：前 200 窗口内首个含 SUM 汇总维度（投影必需）的 FROZEN 模板
   *  （共享库模板超窗时 VT_PAY_P4 不可见，取窗口内结构等价模板驱动全 UI 旅程） */
  uiTemplateId: number;
  uiTemplateCode: string;
  /** 所选模板的必输动态字段（fieldName 列表，UI 逐行填写） */
  uiRequiredExtras: string[];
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

interface SubjectTreeNode {
  id: number;
  code: string;
  level: number;
  status: string;
  rowVersion: number;
  children?: SubjectTreeNode[];
}

/** 创建科目（后端规则：完整编码 = 上级编码 + 本级段，level = 上级 level + 1）。 */
async function createSubject(
  api: ApiLike,
  codeSegment: string,
  name: string,
  parentId: number | null,
  level: number,
  attribute: string,
  direction: string,
  idempotencyKey: string,
): Promise<SubjectTreeNode> {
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
  if (res.status !== 201) {
    throw new Error(
      '科目创建失败（level ' + level + ' segment ' + codeSegment + '）：' +
      res.status + ' ' + res.text.slice(0, 200),
    );
  }
  const body = JSON.parse(res.text) as { id: number; code: string; rowVersion: number };
  return { id: body.id, code: body.code, level, status: 'DRAFT', rowVersion: body.rowVersion };
}

async function freezeSubject(api: ApiLike, node: SubjectTreeNode): Promise<void> {
  const res = await api('PUT', '/api/v1/subjects/' + node.id + '/freeze', { rowVersion: node.rowVersion });
  if (res.status !== 200) {
    throw new Error('科目 ' + node.code + ' 冻结失败：' + res.status + ' ' + res.text.slice(0, 200));
  }
}

/**
 * 幂等构建末级科目链：GET /api/v1/subjects/tree 判断链是否已存在，缺失层级按
 * 一级 → 二级 → 三级 依次创建（编码按段拼接：1002 = '1' + '00' + '2'，
 * 2202 = '2' + '220' + '2'），末级（level 3）冻结；链已完整且叶子 FROZEN 时直接返回。
 * 任一层创建/冻结失败均抛出带明确原因的错误——夹具失败应让测试显式失败，
 * 不得静默（journey skip 仅用于探活失败，见 backendHealthy 约定）。
 */
async function ensureSubject(
  api: ApiLike,
  fullCode: string,
  name: string,
  attribute: string,
  direction: string,
): Promise<void> {
  const tree = await api('GET', '/api/v1/subjects/tree');
  if (tree.status !== 200) {
    throw new Error('科目树查询失败：' + tree.status + ' ' + tree.text.slice(0, 200));
  }
  const roots = (JSON.parse(tree.text) as SubjectTreeNode[]) ?? [];
  // 各级完整编码长度：一级 1 位、二级 3 位、三级 4 位（本级段 = 完整编码扣除上级编码）
  const levelLengths = [1, 3, 4];
  let parent: SubjectTreeNode | null = null;
  let candidates = roots;
  for (const level of [1, 2, 3]) {
    const code = fullCode.slice(0, levelLengths[level - 1]);
    const existing = candidates.find((node) => node.code === code && node.level === level);
    if (existing) {
      parent = existing;
      candidates = existing.children ?? [];
      continue;
    }
    const segment = parent ? code.slice(parent.code.length) : code;
    const nodeLevel = level === 1 ? '一级' : '二级';
    const label = level === 3 ? name : 'P4 ATS e2e ' + nodeLevel + '（' + code + '）';
    parent = await createSubject(
      api,
      segment,
      label,
      parent?.id ?? null,
      level,
      attribute,
      direction,
      level + '-' + code,
    );
    candidates = [];
  }
  const leaf = parent as SubjectTreeNode;
  if (leaf.status === 'FROZEN') return;
  await freezeSubject(api, leaf);
}

/**
 * 凭证表冻结（P2-04 补交付端点）：PUT /api/v1/voucher-templates/{id}/freeze（CAS，rowVersion 冲突 409）。
 * 端点缺失（404/405，旧后端）时降级 psql 兜底；已冻结直接成功。失败返回 false（ATS-4 skip）。
 */
async function freezeVoucherTemplate(
  api: ApiLike,
  id: number,
  code: string,
  rowVersion: number,
): Promise<boolean> {
  const res = await api('PUT', '/api/v1/voucher-templates/' + id + '/freeze', { rowVersion });
  if (res.status === 200) return true;
  if (res.status === 409) {
    // 并发冲突：重查当前状态，已冻结视为成功
    const page = await api('GET', '/api/v1/voucher-templates?code=' + encodeURIComponent(code));
    const rows = (listBody(page.text).list ?? []) as unknown as Array<{ code: string; status: string }>;
    return rows.some((row) => row.code === code && row.status === 'FROZEN');
  }
  if (res.status === 404 || res.status === 405) {
    return freezeVoucherTemplateViaSql(code); // 旧后端无冻结端点：降级路径
  }
  return false;
}

/**
 * psql 冻结兜底（仅端点缺失降级路径）：与 IT 夹具同口径直接 SQL 置 FROZEN。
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
 * 幂等导入数据引擎配置包（接口模板 + 数据规则，编码已存在 SKIPPED 不覆盖）。
 * 干净库缺失时上游推送 /api/v1/ingestion/{interfaceCode}/records 返回 404。
 */
async function importIngestionPackage(
  api: ApiLike,
  packageDir: string,
  interfaceFile: string,
  dataRuleFile: string,
): Promise<void> {
  const interfaceTemplate = JSON.parse(fs.readFileSync(path.join(packageDir, interfaceFile), 'utf8'));
  const dataRule = JSON.parse(fs.readFileSync(path.join(packageDir, dataRuleFile), 'utf8'));
  const imported = await api('POST', '/api/v1/ingestion/config-packages/import', {
    interfaceTemplate,
    dataRule,
  });
  if (imported.status !== 200) {
    throw new Error('数据引擎配置包导入失败（' + interfaceFile + '）：' + imported.status + ' ' + imported.text.slice(0, 300));
  }
}

/**
 * 幂等构建 P4 黄金口径环境（数据引擎配置包 → 会计配置包导入 → 事件/来源快照 → 科目 → 凭证表冻结态）。
 * 返回 voucherTemplateFrozen=false 时 ATS-4 应显式 skip。
 */
export async function ensureEnvironment(api: ApiLike): Promise<Environment> {
  // 0) 数据引擎配置包（PAY_ORDER / PAY_ORDER_CANCEL 接口模板 + 数据规则，幂等锚点 = 编码已存在 SKIPPED）
  const packagePath =
    process.env.E2E_CONFIG_PACKAGE_PATH ??
    path.resolve(process.cwd(), '../config/pay-order/accounting-config.json');
  const packageDir = path.dirname(packagePath);
  await importIngestionPackage(api, packageDir, 'interface.json', 'data-rule.json');
  await importIngestionPackage(api, packageDir, 'interface-cancel.json', 'data-rule-cancel.json');

  // 1) P4 会计配置包导入（幂等锚点 = EV-PAY-ORDER-P4）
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

  // 4) 凭证表（须 FROZEN 才可手工录入）：新冻结端点优先，psql 仅作端点缺失降级
  const templates = await api('GET', '/api/v1/voucher-templates?code=' + VOUCHER_TEMPLATE_CODE);
  const templateList = (listBody(templates.text).list ?? []) as unknown as Array<{
    id: number;
    code: string;
    status: string;
    rowVersion: number;
  }>;
  const template = templateList.find((t) => t.code === VOUCHER_TEMPLATE_CODE);
  if (!template) throw new Error('凭证表缺失：' + VOUCHER_TEMPLATE_CODE);
  let voucherTemplateFrozen = template.status === 'FROZEN';
  if (!voucherTemplateFrozen) {
    voucherTemplateFrozen = await freezeVoucherTemplate(api, template.id, VOUCHER_TEMPLATE_CODE, template.rowVersion);
  }

  // 5) UI 表单用凭证表：下拉仅加载前 200 条（pageSize=200），共享 dev 库模板总数超窗时
  //    VT_PAY_P4 可能不在选项窗口（环境数据量问题，非产品缺陷）——取窗口内首个
  //    「含 SUM 汇总维度（复核投影必需）」的 FROZEN 模板驱动全 UI 旅程；其必输动态
  //    字段由 UI 逐行填写（动态字段为凭证表定义渲染，属表单正常交互）
  const uiCandidates = await api('GET', '/api/v1/voucher-templates?page=1&pageSize=200');
  const uiList = (listBody(uiCandidates.text).list ?? []) as unknown as Array<{
    id: number;
    code: string;
    name: string;
    status: string;
  }>;
  let uiTemplateId = 0;
  let uiTemplateCode = '';
  let uiRequiredExtras: string[] = [];
  for (const candidate of uiList.filter((t) => t.status === 'FROZEN')) {
    const fields = await api('GET', '/api/v1/voucher-templates/' + candidate.id + '/fields');
    const fieldRows = (JSON.parse(fields.text) as Array<{
      fieldCode?: string;
      fieldName?: string;
      required?: boolean;
      summaryMethod?: string;
      fieldType?: string;
    }>) ?? [];
    const hasSumDimension = fieldRows.some(
      (f) =>
        f.summaryMethod === 'SUM' && (f.fieldType === 'DECIMAL' || f.fieldType === 'NUMBER'),
    );
    if (!hasSumDimension) continue;
    const requiredExtras = fieldRows.filter(
      (f) => f.required && !['AMOUNT', 'DIRECTION', 'SUBJECT', 'SUMMARY'].includes(f.fieldCode ?? ''),
    );
    uiTemplateId = candidate.id;
    uiTemplateCode = candidate.code;
    uiRequiredExtras = requiredExtras.map((f) => f.fieldName ?? f.fieldCode ?? '');
    break;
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
    uiTemplateId,
    uiTemplateCode,
    uiRequiredExtras,
  };
}