package com.jitong.core.group;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/**
 * 哪些工序需要"多人合报"。管理员可以改，不用改代码再发版。
 */
@Entity
@Table(name = "group_processes")
@Getter
@Setter
@NoArgsConstructor
public class GroupProcess {

    @Id
    @Column(name = "process_name", length = 64)
    private String processName;

    @Column(nullable = false)
    private boolean enabled = true;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;
}
