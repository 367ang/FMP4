package com.fmp.accounting.job.service;

import com.fmp.accounting.shared.batch.BatchHandler;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 已注册 {@link BatchHandler} 的 jobType 登记：worker 认领循环与「任务中心创建批次/计划任务
 * 的 jobType 校验」共用同一份注册表（单一来源），未注册类型在入口即拒绝（400），
 * 避免产出永远 PENDING 的无人认领批次。
 */
@Component
public class BatchHandlerRegistry {

    private final Map<String, BatchHandler> handlers;

    public BatchHandlerRegistry(List<BatchHandler> handlerList) {
        this.handlers = handlerList.stream()
                .collect(Collectors.toMap(BatchHandler::jobType, Function.identity()));
    }

    /** jobType 是否已注册 BatchHandler。 */
    public boolean isRegistered(String jobType) {
        return handlers.containsKey(jobType);
    }

    /** 全部已注册 jobType（worker 按类型名确定性顺序认领）。 */
    public Set<String> registeredTypes() {
        return handlers.keySet();
    }

    /** 按 jobType 取 handler（worker 认领后编排用）。 */
    public BatchHandler get(String jobType) {
        return handlers.get(jobType);
    }

    /**
     * 按已注册 handler 校验批次参数（工单 11：计划任务创建/更新与批次创建入口共用；
     * 未注册类型由调用方先经 {@link #isRegistered} 校验，此处对未注册类型保持不校验）。
     */
    public void validateParams(String jobType, String params) {
        BatchHandler handler = handlers.get(jobType);
        if (handler != null) {
            handler.validateParams(params);
        }
    }
}
