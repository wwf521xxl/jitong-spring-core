package com.jitong.core.group;

import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface GroupProcessRepository extends JpaRepository<GroupProcess, String> {

    List<GroupProcess> findByEnabledTrue();

    List<GroupProcess> findAllByOrderByProcessNameAsc();
}
