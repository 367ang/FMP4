package com.fmp.accounting.audit.service;

import com.fmp.accounting.audit.api.Audited;
import com.fmp.accounting.audit.domain.AuditAction;
import org.springframework.stereotype.Service;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 测试夹具：以 {@link Audited} 注解的最小写操作验证审计切面链路。
 *
 * <p>位于 test 源集，替代原生产源集中的 {@code AuditDemoService}——生产代码不携带演示行为，
 * 审计切面的集成验证仍可经本夹具完成。
 */
@Service
public class AuditedDemoFixture {

    private final Map<String, String> demoStore = new ConcurrentHashMap<>();

    public record DemoSubject(String id, String code, String name) {
    }

    @Audited(action = AuditAction.UPDATE, objectType = "demo_subject",
            objectId = "#id", operator = "#operator",
            beforeValue = "#oldName", afterValue = "#result")
    public DemoSubject rename(String operator, String id, String newName, String oldName) {
        demoStore.put(id, newName);
        return new DemoSubject(id, "DEMO-" + id, newName);
    }

    @Audited(action = AuditAction.CREATE, objectType = "demo_subject",
            objectId = "#result.id", operator = "#operator")
    public DemoSubject create(String operator, String name) {
        String id = UUID.randomUUID().toString().substring(0, 8);
        demoStore.put(id, name);
        return new DemoSubject(id, "DEMO-" + id, name);
    }

    @Audited(action = AuditAction.DELETE, objectType = "demo_subject",
            objectId = "#id", operator = "#operator")
    public void deleteFailing(String operator, String id) {
        throw new IllegalStateException("演示删除失败");
    }
}
