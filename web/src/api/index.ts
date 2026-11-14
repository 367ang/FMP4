/**
 * api — OpenAPI 生成类型与请求客户端（P1-04-b）。
 *
 * <ul>
 *   <li>{@link ./schema.d.ts} 由 openapi-typescript 从后端契约生成，**勿手改**（重新生成见仓库 scripts/gen-api.sh）；</li>
 *   <li>{@link ./client} 轻量 fetch 封装，统一错误体 {@link ApiError}；</li>
 *   <li>各资源 API（如 {@link ./valueSet}）字段类型全部来自生成类型，不手写。</li>
 * </ul>
 */
export { httpClient, ApiError } from './client';
export type { ErrorResponse } from './client';
export * from './valueSet';
