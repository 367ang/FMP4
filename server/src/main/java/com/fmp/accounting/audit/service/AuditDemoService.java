package com.fmp.accounting.audit.service;

import com.fmp.accounting.audit.api.Audited;
import com.fmp.accounting.audit.domain.AuditAction;
import org.springframework.stereotype.Service;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 审计注解接入示例（P1-06-b DoD：一个写操作打通）。
 *
 * <p>演示一个最小"科目重命名"写操作：方法被 {@link Audited} 注解后，
 * 由切面自动写入 audit_log，集成测试验证留痕可查。
 * 该示例仅用于打通链路，不承担真实主数据职责。
 */
@Service
public class AuditDemoService {

    /** 演示用内存存储，避免依赖其他模块表 */
    private final Map<String, String> demoStore = new ConcurrentHashMap<>();

    public record DemoSubject(String id, String code, String name) {
    }

    /**
     * 修改示例对象名称并留痕。
     *
     * @param operator 操作者
     * @param id       对象 ID
     * @param newName  新名称
     * @return 修改后的对象
     */
    @Audited(action = AuditAction.UPDATE, objectType = "demo_subject",
            objectId = "#id", operator = "#operator",
            beforeValue = "#oldName", afterValue = "#result")
    public DemoSubject rename(String operator, String id, String newName, String oldName) {
        demoStore.put(id, newName);
        return new DemoSubject(id, "DEMO-" + id, newName);
    }

    /**
     * 新增示例对象并留痕（演示 CREATE 动作与默认 afterValue 序列化）。
     */
    @Audited(action = AuditAction.CREATE, objectType = "demo_subject",
            objectId = "#result.id", operator = "#operator")
    public DemoSubject create(String operator, String name) {
        String id = UUID.randomUUID().toString().substring(0, 8);
        demoStore.put(id, name);
        return new DemoSubject(id, "DEMO-" + id, name);
    }

    /**
     * 抛异常的写操作：验证失败路径留痕（result=FAIL）。
     */
    @Audited(action = AuditAction.DELETE, objectType = "demo_subject",
            objectId = "#id", operator = "#operator")
    public void deleteFailing(String operator, String id) {
        throw new IllegalStateException("演示删除失败");
    }
}
