package com.safar.hotels.repository;

import com.safar.hotels.entity.MarkupRule;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface MarkupRuleRepository extends JpaRepository<MarkupRule, UUID> {

    List<MarkupRule> findByActiveTrue();

    List<MarkupRule> findAllByOrderByPriorityDescCreatedAtDesc();
}
