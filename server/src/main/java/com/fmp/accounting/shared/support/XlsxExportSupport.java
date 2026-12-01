package com.fmp.accounting.shared.support;

import com.fmp.accounting.shared.api.BizException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;

import java.io.OutputStream;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Supplier;

/**
 * 统一导出执行模板（P5-06，shared/support，无业务逻辑）：集中承载「先 COUNT 校验上限 →
 * keyset 分批迭代 → {@link XlsxStreamer} 流式写出 → 统一下载响应头」的执行骨架，
 * 调用方（凭证/事件账务/报表导出）只传入计数、列定义与行来源函数——
 * 导出端点放在拥有查询的模块旁，口径由同一查询服务保证（概要设计 §10.3）。
 *
 * <p><b>调用约定：</b>
 * <ul>
 *   <li>控制器先以同条件 COUNT，同步调用 {@link #checkLimit}（超限抛 422 统一错误体，
 *       错误码由调用方传入，如 {@code POST_EXPORT_TOO_LARGE}），再返回
 *       {@link #streamingXlsx} 的异步流式响应；</li>
 *   <li>流式侧经 {@link #write} + {@link #keysetIterator}：批次大小 {@code fmp.export.batch-size}
 *       （默认 2,000），fetcher 自管 keyset 排序键，本批不足一批即认为取尽；</li>
 *   <li>行来源按列定义顺序给出值（TEXT 传 String、DECIMAL 传 BigDecimal、DATE 传 LocalDate），
 *       可空列传 null（写空单元格）。</li>
 * </ul>
 */
@Component
public class XlsxExportSupport {

    /** xlsx 媒体类型（统一导出） */
    private static final MediaType XLSX = MediaType.parseMediaType(
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");

    /** 单次导出行数上限（fmp.export.max-rows，默认 100000；测试调低覆盖 422） */
    private final int maxRows;

    /** keyset 分批大小（fmp.export.batch-size，默认 2000；测试调小覆盖跨批迭代） */
    private final int batchSize;

    public XlsxExportSupport(@Value("${fmp.export.max-rows:100000}") int maxRows,
                             @Value("${fmp.export.batch-size:2000}") int batchSize) {
        if (maxRows <= 0) {
            throw new IllegalArgumentException("maxRows 必须为正数");
        }
        if (batchSize <= 0) {
            throw new IllegalArgumentException("batchSize 必须为正数");
        }
        this.maxRows = maxRows;
        this.batchSize = batchSize;
    }

    /** 导出行数上限（供调用方文案/校验复用） */
    public int maxRows() {
        return maxRows;
    }

    /**
     * 超限校验：同条件 COUNT 超过上限抛 422 统一错误体（同步抛出，确保错误体不会被
     * 已发出的 xlsx 响应头污染）。错误码由调用方传入（如 POST_EXPORT_TOO_LARGE）。
     */
    public void checkLimit(long count, String errorCode) {
        if (count > maxRows) {
            throw BizException.unprocessable(errorCode,
                    "导出行数超过上限 " + maxRows + "，请缩小查询范围",
                    Map.of("total", count, "maxRows", maxRows));
        }
    }

    /**
     * keyset 分批行迭代器：每次取一批（{@code batchSize} 行），fetcher 自管排序键——
     * 本批不足一批即认为取尽。排序键（与分页查询一致的键）由 fetcher 闭包维护。
     */
    public Iterator<List<?>> keysetIterator(BatchFetcher fetcher) {
        Objects.requireNonNull(fetcher, "fetcher 不能为空");
        return new Iterator<>() {
            private final Deque<List<?>> buffer = new ArrayDeque<>();
            private boolean exhausted;

            @Override
            public boolean hasNext() {
                while (buffer.isEmpty() && !exhausted) {
                    List<List<?>> batch = fetcher.nextBatch(batchSize);
                    Objects.requireNonNull(batch, "nextBatch 不得返回 null");
                    exhausted = batch.size() < batchSize;
                    buffer.addAll(batch);
                }
                return !buffer.isEmpty();
            }

            @Override
            public List<?> next() {
                List<?> row = buffer.poll();
                if (row == null) {
                    throw new IllegalStateException("导出行迭代器越界（未先 hasNext）");
                }
                return row;
            }
        };
    }

    /**
     * 经 shared 流式 xlsx 公共件写出（行数上限同 {@code fmp.export.max-rows}，
     * 兜底防止 COUNT 后并发写入击穿上限）。
     */
    public void write(OutputStream out, List<XlsxColumn> columns,
                      Supplier<? extends Iterator<? extends List<?>>> rows) {
        new XlsxStreamer(maxRows).write(out, columns, rows.get());
    }

    /** xlsx 下载响应：统一 Content-Type 与 attachment 文件名（RFC 5987 {@code filename*}） */
    public ResponseEntity<StreamingResponseBody> streamingXlsx(String fileName, StreamingResponseBody body) {
        String encoded = URLEncoder.encode(fileName, StandardCharsets.UTF_8).replace("+", "%20");
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename*=UTF-8''" + encoded)
                .contentType(XLSX)
                .body(body);
    }

    /** keyset 批次拉取函数：实现方自管排序键与游标，返回与列定义对齐的行值列表 */
    @FunctionalInterface
    public interface BatchFetcher {

        /** 取下一批（最多 {@code limit} 行；空列表表示取尽） */
        List<List<?>> nextBatch(int limit);
    }
}
