package com.jitong.core.group;

import com.jitong.core.audit.AuditService;
import com.jitong.core.common.ApiException;
import com.jitong.core.config.JitongProperties;
import com.jitong.core.security.UserPrincipal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 合报工序字典：读走缓存（默认 60 秒），写走事务并写审计。
 *
 * <p>之前这三个工序名写死在 {@code ReportingService} 里，加一道工序要改代码重新发版；
 * 现在放进 {@code group_processes}，厂长在管理端改完即可生效。
 */
@Service
@RequiredArgsConstructor
public class GroupProcessService {

    private static final int MAX_NAMES = 20;
    private static final int MAX_NAME_LENGTH = 64;

    private final GroupProcessRepository repository;
    private final AuditService auditService;
    private final JitongProperties properties;
    private final Clock clock;

    private volatile Set<String> cache;
    private volatile Instant loadedAt;

    /** 扫码时判断该工序是否需要开合报组。 */
    public boolean isGroupProcess(String processName) {
        if (processName == null || processName.isBlank()) {
            return false;
        }
        return currentNames().contains(processName.trim());
    }

    @Transactional(readOnly = true)
    public List<GroupProcessView> list() {
        return repository.findAllByOrderByProcessNameAsc().stream()
                .map(GroupProcessView::of)
                .toList();
    }

    /** 整体替换"需要合报"的工序集合；没列出的已有工序会被置为禁用，不会删除。 */
    @Transactional
    public List<GroupProcessView> replaceEnabled(UserPrincipal actor, List<String> names) {
        Set<String> enabled = normalize(names);
        Map<String, GroupProcess> existing = repository.findAll().stream()
                .collect(Collectors.toMap(GroupProcess::getProcessName, Function.identity()));
        Instant now = Instant.now(clock);

        for (GroupProcess process : existing.values()) {
            process.setEnabled(enabled.contains(process.getProcessName()));
        }
        for (String name : enabled) {
            if (!existing.containsKey(name)) {
                GroupProcess process = new GroupProcess();
                process.setProcessName(name);
                process.setEnabled(true);
                process.setCreatedAt(now);
                existing.put(name, process);
            }
        }
        repository.saveAll(existing.values());
        repository.flush();

        auditService.record(actor.id(), "group_process.update", "group_process", null,
                "合报工序：" + (enabled.isEmpty() ? "（空）" : String.join("、", enabled)));
        refresh();
        return list();
    }

    /** 管理端保存后、以及测试里需要立即生效时调用。 */
    public synchronized void refresh() {
        Set<String> names = repository.findByEnabledTrue().stream()
                .map(GroupProcess::getProcessName)
                .collect(Collectors.toUnmodifiableSet());
        this.cache = names;
        this.loadedAt = Instant.now(clock);
    }

    private Set<String> currentNames() {
        Set<String> snapshot = cache;
        Instant at = loadedAt;
        Duration ttl = properties.getGroupProcessCache();
        if (snapshot != null && at != null && !ttl.isZero() && !ttl.isNegative()
                && Instant.now(clock).isBefore(at.plus(ttl))) {
            return snapshot;
        }
        refresh();
        return cache;
    }

    private Set<String> normalize(List<String> names) {
        if (names == null) {
            throw ApiException.badRequest("请提供合报工序列表");
        }
        Set<String> result = new LinkedHashSet<>();
        for (String raw : names) {
            if (raw == null || raw.isBlank()) {
                continue;
            }
            String name = raw.trim();
            if (name.length() > MAX_NAME_LENGTH) {
                throw ApiException.badRequest("工序名过长：" + name);
            }
            result.add(name);
        }
        if (result.size() > MAX_NAMES) {
            throw ApiException.badRequest("合报工序最多 " + MAX_NAMES + " 个");
        }
        return result;
    }
}
