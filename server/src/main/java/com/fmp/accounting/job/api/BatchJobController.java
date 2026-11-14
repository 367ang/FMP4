package com.fmp.accounting.job.api;

import com.fmp.accounting.job.domain.BatchJob;
import com.fmp.accounting.job.domain.BatchStatus;
import com.fmp.accounting.job.service.BatchJobService;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 批次端点（最小骨架）。认领/心跳/守护由 worker 内部调用，不暴露 HTTP。
 */
@RestController
@RequestMapping("/api/v1/batch-jobs")
public class BatchJobController {

    private final BatchJobService batchJobService;

    public BatchJobController(BatchJobService batchJobService) {
        this.batchJobService = batchJobService;
    }

    public record CreateBatchRequest(String jobType, String params, Long scheduledJobId) {
    }

    public record BatchResponse(Long id, String jobType, BatchStatus status, Integer retryCount) {
        static BatchResponse from(BatchJob j) {
            return new BatchResponse(j.getId(), j.getJobType(), j.getStatus(), j.getRetryCount());
        }
    }

    @PostMapping
    public ResponseEntity<BatchResponse> create(@RequestBody CreateBatchRequest req) {
        BatchJob job = batchJobService.createBatch(req.jobType(), req.params(), req.scheduledJobId());
        return ResponseEntity.status(202).body(BatchResponse.from(job));
    }

    @GetMapping("/{id}")
    public ResponseEntity<BatchResponse> get(@PathVariable long id) {
        BatchJob job = batchJobService.getById(id);
        if (job == null) {
            return ResponseEntity.notFound().build();
        }
        return ResponseEntity.ok(BatchResponse.from(job));
    }

    /** 触发重跑：仅 INTERRUPTED 批次可重置。 */
    @PostMapping("/{id}/rerun")
    public ResponseEntity<BatchResponse> rerun(@PathVariable long id) {
        boolean ok = batchJobService.rerun(id);
        if (!ok) {
            return ResponseEntity.status(409).build();
        }
        return ResponseEntity.status(202).body(BatchResponse.from(batchJobService.getById(id)));
    }
}
