package com.metatrace.server.config;

import com.metatrace.server.dto.TaskDtos.*;
import com.metatrace.server.entity.*;
import com.metatrace.server.repository.*;
import com.metatrace.server.security.AuthPrincipal;
import com.metatrace.server.service.AuditService;
import com.metatrace.server.service.TaskService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.CommandLineRunner;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.*;

@Component
public class DataInitializer implements CommandLineRunner {
    private static final Logger log = LoggerFactory.getLogger(DataInitializer.class);

    private final PermissionRepository permRepo;
    private final RoleRepository roleRepo;
    private final UserRepository userRepo;
    private final RuleVersionRepository ruleVersionRepo;
    private final TaskRecordRepository taskRepo;
    private final PasswordEncoder passwordEncoder;
    private final TaskService taskService;
    private final AuditService auditService;

    @Value("${metatrace.bootstrap.enabled:true}")
    private boolean bootstrapEnabled;

    @Value("${metatrace.bootstrap.admin-password:Admin@123456}")
    private String adminPassword;

    @Value("${metatrace.bootstrap.demo-password:Meta@123456}")
    private String demoPassword;

    public DataInitializer(
        PermissionRepository permRepo,
        RoleRepository roleRepo,
        UserRepository userRepo,
        RuleVersionRepository ruleVersionRepo,
        TaskRecordRepository taskRepo,
        PasswordEncoder passwordEncoder,
        TaskService taskService,
        AuditService auditService
    ) {
        this.permRepo = permRepo;
        this.roleRepo = roleRepo;
        this.userRepo = userRepo;
        this.ruleVersionRepo = ruleVersionRepo;
        this.taskRepo = taskRepo;
        this.passwordEncoder = passwordEncoder;
        this.taskService = taskService;
        this.auditService = auditService;
    }

    @Override
    @Transactional
    public void run(String... args) {
        Map<String, Permission> perms = seedPermissions();
        Role userRole = seedRole("USER", "普通用户", "登录客户端检测与清理本机文件，查看个人清理记录与个人风险统计", "tasks", "SELF",
            List.of("task:create", "task:read", "stats:read", "rule:read"), perms);
        Role adminRole = seedRole("ADMIN", "管理员", "管理账号与角色、维护并发布清理规则版本、查看全局风险与记录（无审计日志读取权）", "dashboard", "ALL",
            List.of("task:create", "task:read", "stats:read", "rule:read", "rule:publish", "user:manage", "role:assign"), perms);
        Role auditorRole = seedRole("AUDITOR", "审计员", "独立审查登录与操作日志、查阅全局清理记录与历史规则、导出脱敏审计报告", "audit", "ALL_READONLY",
            List.of("task:read", "stats:read", "rule:read", "role:read", "audit:read", "audit:export"), perms);

        seedDefaultRuleVersion();

        if (bootstrapEnabled && userRepo.count() == 0) {
            User admin = createSeedUser("admin", "系统管理员", "admin@metatrace.local", "信息安全部", adminRole, adminPassword);
            createSeedUser("auditor", "安全审计员", "auditor@metatrace.local", "合规审计部", auditorRole, demoPassword);
            User alice = createSeedUser("alice", "林晓 (用户甲)", "alice@metatrace.local", "研发中心", userRole, demoPassword);
            User bob = createSeedUser("bob", "周航 (用户乙)", "bob@metatrace.local", "市场运营部", userRole, demoPassword);

            auditService.recordNewTx("OPERATION", admin.getId(), admin.getUsername(), "ADMIN",
                "SYSTEM_BOOTSTRAP", "SYSTEM", "init", "SUCCESS", "初始化预置角色、默认规则 v1 及四个演示测试账号");

            if (taskRepo.count() == 0) {
                seedInitialTasks(alice, bob, admin);
            }
            log.info("MetaTrace 初始化完成：admin / auditor / alice / bob 已就绪");
        }
    }

    private Map<String, Permission> seedPermissions() {
        List<String[]> defs = List.of(
            new String[]{"task:create", "提交清理任务", "文件清理", "登录桌面端检测与清理本机文件并上报脱敏摘要"},
            new String[]{"task:read", "查询清理记录", "文件清理", "按角色数据范围查询任务列表与详情"},
            new String[]{"stats:read", "查看风险统计", "风险监测", "查看扫描量、高风险、残留风险与清理率统计"},
            new String[]{"rule:read", "查看清理规则", "规则管理", "查看生效规则及权限范围内的历史版本"},
            new String[]{"rule:publish", "编辑与发布规则", "规则管理", "维护规则草稿、发布新版本与执行历史回滚"},
            new String[]{"user:manage", "账号管理", "系统管理", "创建账号、启停、解锁与重置密码"},
            new String[]{"role:assign", "角色授权", "系统管理", "查看角色权限矩阵并为其他账号分配角色"},
            new String[]{"role:read", "查看角色权限", "系统管理", "只读查看三类预置角色及对应权限表"},
            new String[]{"audit:read", "查阅审计日志", "安全审计", "独立查阅全部登录日志与操作审计记录"},
            new String[]{"audit:export", "导出审计报告", "安全审计", "导出脱敏审计 CSV 报告并记录导出留痕"}
        );
        Map<String, Permission> map = new LinkedHashMap<>();
        for (String[] d : defs) {
            Permission p = permRepo.findByCode(d[0])
                .orElseGet(() -> permRepo.save(new Permission(d[0], d[1], d[2], d[3])));
            map.put(d[0], p);
        }
        return map;
    }

    private Role seedRole(String code, String name, String desc, String home, String scope, List<String> permCodes, Map<String, Permission> perms) {
        Role role = roleRepo.findByCode(code).orElseGet(() -> new Role(code, name, desc, home, scope));
        role.setName(name);
        role.setDescription(desc);
        role.setHomeRoute(home);
        role.setDataScope(scope);
        Set<Permission> set = new LinkedHashSet<>();
        for (String pc : permCodes) {
            if (perms.containsKey(pc)) set.add(perms.get(pc));
        }
        role.setPermissions(set);
        return roleRepo.save(role);
    }

    private void seedDefaultRuleVersion() {
        if (ruleVersionRepo.count() > 0) return;
        RuleVersion v1 = new RuleVersion();
        v1.setVersionNumber(1);
        v1.setActive(true);
        v1.setPublishedByUsername("system");
        v1.setPublishReason("系统初始基线规则：覆盖 Office、PDF、JPEG 高中低风险元数据字段");
        v1.setPublishedAt(Instant.now().minus(7, ChronoUnit.DAYS));

        Object[][] items = {
            {"gps", "GPS 坐标", "JPEG,PNG", "HIGH", true, true, 1},
            {"machine_name", "计算机名", "DOCX,XLSX,PPTX", "HIGH", true, true, 2},
            {"author", "作者", "DOCX,XLSX,PPTX,PDF,JPEG,PNG", "MEDIUM", true, true, 3},
            {"last_modified_by", "最后修改者", "DOCX,XLSX,PPTX", "MEDIUM", true, true, 4},
            {"company", "所属公司", "DOCX,XLSX,PPTX", "MEDIUM", true, true, 5},
            {"device_model", "设备型号", "JPEG,PNG", "MEDIUM", true, true, 6},
            {"camera_make", "相机厂商", "JPEG,PNG", "LOW", true, true, 7},
            {"capture_time", "拍摄时间", "JPEG,PNG", "LOW", true, true, 8},
            {"software", "生成软件", "PDF,DOCX,XLSX,PPTX,PNG", "LOW", true, false, 9},
            {"created_time", "创建时间", "DOCX,XLSX,PPTX,PDF,PNG", "LOW", true, false, 10}
        };

        for (Object[] row : items) {
            RuleItem ri = new RuleItem();
            ri.setRuleVersion(v1);
            ri.setFieldKey((String) row[0]);
            ri.setFieldLabel((String) row[1]);
            ri.setFormats((String) row[2]);
            ri.setRiskLevel((String) row[3]);
            ri.setEnabled((Boolean) row[4]);
            ri.setDefaultClean((Boolean) row[5]);
            ri.setSortOrder((Integer) row[6]);
            v1.getItems().add(ri);
        }
        ruleVersionRepo.save(v1);
    }

    private User createSeedUser(String username, String displayName, String email, String dept, Role role, String rawPwd) {
        User u = new User();
        u.setUsername(username);
        u.setDisplayName(displayName);
        u.setEmail(email);
        u.setDepartment(dept);
        u.setRole(role);
        u.setStatus("ACTIVE");
        u.setPasswordHash(passwordEncoder.encode(rawPwd));
        u.setMustChangePassword(false);
        return userRepo.save(u);
    }

    private void seedInitialTasks(User alice, User bob, User admin) {
        Instant now = Instant.now();
        AuthPrincipal aliceP = toPrincipal(alice);
        AuthPrincipal bobP = toPrincipal(bob);
        AuthPrincipal adminP = toPrincipal(admin);

        // Alice: clean JPEG + DOCX task 2 days ago
        taskService.submitTask(aliceP, new TaskSubmitRequest(
            "seed-alice-001", 1,
            now.minus(2, ChronoUnit.DAYS).minus(5, ChronoUnit.MINUTES),
            now.minus(2, ChronoUnit.DAYS),
            List.of(
                new SummaryGroupInput("JPEG", "SCANNED", "CLEANED", "HIGH", "NONE", null, 4),
                new SummaryGroupInput("DOCX", "SCANNED", "CLEANED", "MEDIUM", "NONE", null, 3),
                new SummaryGroupInput("DOCX", "SCANNED", "NO_HIT", "NONE", "NONE", null, 2)
            ),
            List.of(
                new FieldStatInput("gps", "GPS 坐标", 4, 4, 0),
                new FieldStatInput("device_model", "设备型号", 4, 4, 0),
                new FieldStatInput("author", "作者", 3, 3, 0)
            )
        ));

        // Alice: partial PDF + XLSX task today
        taskService.submitTask(aliceP, new TaskSubmitRequest(
            "seed-alice-002", 1,
            now.minus(4, ChronoUnit.HOURS).minus(2, ChronoUnit.MINUTES),
            now.minus(4, ChronoUnit.HOURS),
            List.of(
                new SummaryGroupInput("XLSX", "SCANNED", "CLEANED", "HIGH", "NONE", null, 2),
                new SummaryGroupInput("PDF", "SCANNED", "PARTIAL", "MEDIUM", "LOW", null, 2),
                new SummaryGroupInput("PDF", "SCANNED", "NO_HIT", "NONE", "NONE", null, 1)
            ),
            List.of(
                new FieldStatInput("machine_name", "计算机名", 2, 2, 0),
                new FieldStatInput("author", "作者", 2, 2, 0),
                new FieldStatInput("software", "生成软件", 2, 0, 2)
            )
        ));

        // Bob: JPEG with residual high risk + PPTX yesterday
        taskService.submitTask(bobP, new TaskSubmitRequest(
            "seed-bob-001", 1,
            now.minus(1, ChronoUnit.DAYS).minus(3, ChronoUnit.MINUTES),
            now.minus(1, ChronoUnit.DAYS),
            List.of(
                new SummaryGroupInput("JPEG", "SCANNED", "PARTIAL", "HIGH", "MEDIUM", null, 3),
                new SummaryGroupInput("JPEG", "SCANNED", "UNTOUCHED", "HIGH", "HIGH", null, 1),
                new SummaryGroupInput("PPTX", "SCANNED", "CLEANED", "MEDIUM", "NONE", null, 4)
            ),
            List.of(
                new FieldStatInput("gps", "GPS 坐标", 4, 3, 1),
                new FieldStatInput("device_model", "设备型号", 4, 0, 4),
                new FieldStatInput("company", "所属公司", 4, 4, 0)
            )
        ));

        // Admin: DOCX compliance check 3 days ago
        taskService.submitTask(adminP, new TaskSubmitRequest(
            "seed-admin-001", 1,
            now.minus(3, ChronoUnit.DAYS).minus(4, ChronoUnit.MINUTES),
            now.minus(3, ChronoUnit.DAYS),
            List.of(
                new SummaryGroupInput("DOCX", "SCANNED", "CLEANED", "HIGH", "NONE", null, 3),
                new SummaryGroupInput("PDF", "SCANNED", "CLEANED", "MEDIUM", "NONE", null, 5),
                new SummaryGroupInput("PDF", "FAILED", "FAILED", "NONE", "NONE", "ENCRYPTED_FILE", 1)
            ),
            List.of(
                new FieldStatInput("machine_name", "计算机名", 3, 3, 0),
                new FieldStatInput("author", "作者", 8, 8, 0),
                new FieldStatInput("last_modified_by", "最后修改者", 3, 3, 0)
            )
        ));
    }

    private AuthPrincipal toPrincipal(User u) {
        return new AuthPrincipal(
            u.getId(), u.getUsername(), u.getDisplayName(),
            u.getRole().getCode(), u.getRole().getName(), u.getRole().getDataScope(),
            "seed-session", false, Set.of("task:create", "task:read", "stats:read")
        );
    }
}
