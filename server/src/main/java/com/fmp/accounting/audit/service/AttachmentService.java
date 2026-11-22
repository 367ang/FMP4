package com.fmp.accounting.audit.service;

import com.fmp.accounting.audit.domain.Attachment;
import com.fmp.accounting.audit.domain.AttachmentValidator;
import com.fmp.accounting.audit.infra.AttachmentMapper;
import io.minio.BucketExistsArgs;
import org.springframework.scheduling.annotation.Scheduled;
import io.minio.GetObjectArgs;
import io.minio.MakeBucketArgs;
import io.minio.MinioClient;
import io.minio.PutObjectArgs;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.InputStream;
import java.security.MessageDigest;
import java.util.List;
import java.util.HexFormat;
import java.util.UUID;

/**
 * 附件服务（P1-08-b）：MinIO 私有桶上传 + 鉴权下载样本，扩展名/MIME/大小校验（§11.3）。
 *
 * <p>私有桶 {@code fmp-attachment}：桶本身不开放匿名访问，下载一律经后端鉴权端点
 * （本骨架由 API 层做最小鉴权，正式权限模型由 iam 模块接管）。对象 key 用 UUID，
 * 不复用原始文件名，防遍历与注入。
 *
 * <p>事务语义（§8.3）：对象存储不在数据库长事务内——先写对象存储，再在同一短事务内
 * 插入元数据；对象写失败则整体失败，不产生孤儿元数据。
 */
@Service
public class AttachmentService {

    private static final Logger log = LoggerFactory.getLogger(AttachmentService.class);

    private final MinioClient minioClient;
    private final AttachmentMapper attachmentMapper;
    private final String bucket;

    /** 临时对象保留时长（小时，超时未确认即定时清理） */
    @Value("${fmp.attachment.cleanup-after-hours:24}")
    private long cleanupAfterHours;

    public AttachmentService(MinioClient minioClient,
                             AttachmentMapper attachmentMapper,
                             @Value("${fmp.attachment.bucket:fmp-attachment}") String bucket) {
        this.minioClient = minioClient;
        this.attachmentMapper = attachmentMapper;
        this.bucket = bucket;
    }

    /** 应用就绪后确保私有桶存在（幂等，可重复启动） */
    @EventListener(ApplicationReadyEvent.class)
    public void ensureBucket() {
        try {
            boolean exists = minioClient.bucketExists(BucketExistsArgs.builder().bucket(bucket).build());
            if (!exists) {
                minioClient.makeBucket(MakeBucketArgs.builder().bucket(bucket).build());
                log.info("MinIO 私有桶已创建: {}", bucket);
            } else {
                log.info("MinIO 私有桶已存在: {}", bucket);
            }
        } catch (Exception e) {
            // 桶初始化失败不影响进程存活（§12.2 readiness 不因附件故障误判账务进程）
            log.error("MinIO 私有桶初始化失败: {}", bucket, e);
        }
    }

    /**
     * 上传附件：先校验（扩展名/MIME/大小），写 MinIO 私有桶，再落元数据。
     *
     * @param objectType  业务对象类型（如 voucher）
     * @param objectId    业务对象 ID
     * @param fileName    原始文件名
     * @param contentType MIME
     * @param content     文件流（大小须等于 sizeBytes）
     * @param sizeBytes   文件大小
     * @param uploadedBy  上传人
     * @return 附件元数据（含 id）
     */
    @Transactional
    public Attachment upload(String objectType, String objectId, String fileName,
                             String contentType, InputStream content, long sizeBytes,
                             String uploadedBy) {
        // §11.3 校验：扩展名/MIME/大小（一次性给出全部不符合项）
        AttachmentValidator.validate(fileName, contentType, sizeBytes);

        String extension = AttachmentValidator.extensionOf(fileName);
        String objectKey = UUID.randomUUID().toString().replace("-", "") + "." + extension;
        String sha256 = null;
        try {
            // 读入字节以计算摘要并上传（样本端点限制 10MB，可全量读内存）
            byte[] bytes = content.readAllBytes();
            sha256 = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
            minioClient.putObject(PutObjectArgs.builder()
                    .bucket(bucket)
                    .object(objectKey)
                    .stream(new java.io.ByteArrayInputStream(bytes), bytes.length, -1)
                    .contentType(contentType)
                    .build());
        } catch (Exception e) {
            throw new IllegalStateException("附件写入对象存储失败", e);
        }

        Attachment attachment = new Attachment();
        attachment.setObjectType(objectType);
        attachment.setObjectId(objectId);
        attachment.setBucket(bucket);
        attachment.setObjectKey(objectKey);
        attachment.setFileName(fileName);
        attachment.setExtension(extension);
        attachment.setContentType(contentType);
        attachment.setSizeBytes(sizeBytes);
        attachment.setSha256(sha256);
        attachment.setUploadedBy(uploadedBy);
        attachmentMapper.insert(attachment);
        log.info("附件上传成功: id={}, objectType={}, objectId={}, sizeBytes={}",
                attachment.getId(), objectType, objectId, sizeBytes);
        return attachment;
    }

    /**
     * 鉴权下载：按元数据定位对象并回流内容（调用方需已完成鉴权）。
     *
     * @param id 附件 ID
     * @return 元数据 + 内容流
     */
    public Download download(Long id) {
        Attachment meta = attachmentMapper.findById(id);
        if (meta == null) {
            throw new IllegalArgumentException("附件不存在: " + id);
        }
        try {
            InputStream stream = minioClient.getObject(GetObjectArgs.builder()
                    .bucket(meta.getBucket())
                    .object(meta.getObjectKey())
                    .build());
            return new Download(meta, stream);
        } catch (Exception e) {
            throw new IllegalStateException("附件读取失败: " + id, e);
        }
    }

    public Attachment findMeta(Long id) {
        return attachmentMapper.findById(id);
    }

    /**
     * 按业务对象查询附件列表（P4-12 手工凭证详情回显：元数据即可，回流内容走 download）。
     */
    @Transactional(readOnly = true)
    public List<Attachment> listByObject(String objectType, String objectId) {
        return attachmentMapper.selectByObject(objectType, objectId);
    }

    /**
     * 上传临时附件（P4-11 确认流第一步）：对象与元数据即刻落盘，状态 PENDING；
     * 业务事务提交后经 {@link #confirm} 绑定业务对象转 CONFIRMED；未确认的超时临时对象
     * 由 {@link #cleanupPendingAttachments()} 定时清理（只触附件表，不拖账务行锁）。
     */
    @Transactional
    public Attachment uploadTemp(String fileName, String contentType,
                                 InputStream content, long sizeBytes, String uploadedBy) {
        Attachment attachment = upload("voucher", "PENDING", fileName, contentType,
                content, sizeBytes, uploadedBy);
        attachment.setStatus("PENDING");
        attachmentMapper.updateStatus(attachment.getId(), "PENDING");
        return attachment;
    }

    /**
     * 确认临时附件（P4-11 确认流第二步）：加入调用方业务事务——随凭证保存同一提交绑定。
     *
     * @param ids        临时附件 id 清单
     * @param objectType 业务对象类型（voucher）
     * @param objectId   业务对象 id
     * @return 确认行数（少于 ids 数量即存在非 PENDING/已失效附件，调用方整体失败）
     */
    @Transactional
    public int confirm(List<Long> ids, String objectType, String objectId) {
        if (ids == null || ids.isEmpty()) {
            return 0;
        }
        return attachmentMapper.confirm(ids, objectType, objectId);
    }

    /**
     * 定时清理超时未确认的临时附件（§11.3 失败定时清理；只触附件表与对象存储，
     * 不触 voucher/entry_line 行锁）。清理异常不中断调度线程。
     */
    @Scheduled(fixedDelayString = "${fmp.attachment.cleanup-interval-ms:3600000}")
    public void cleanupPendingAttachments() {
        try {
            var before = java.time.OffsetDateTime.now()
                    .minusHours(cleanupAfterHours);
            for (Attachment meta : attachmentMapper.findPendingBefore(before)) {
                try {
                    minioClient.removeObject(io.minio.RemoveObjectArgs.builder()
                            .bucket(meta.getBucket())
                            .object(meta.getObjectKey())
                            .build());
                } catch (Exception e) {
                    log.warn("临时附件对象清理失败（保留元数据待下轮重试）: id={}", meta.getId(), e);
                    continue;
                }
                attachmentMapper.deleteById(meta.getId());
                log.info("超时临时附件已清理: id={}, fileName={}", meta.getId(), meta.getFileName());
            }
        } catch (Exception e) {
            log.error("临时附件清理调度异常（不中断调度线程）", e);
        }
    }

    /** 下载结果：元数据 + 内容流（调用方负责关闭流） */
    public record Download(Attachment meta, InputStream content) {
    }
}
