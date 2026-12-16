package com.gomezsystems.minierp.repository;

import com.gomezsystems.minierp.model.GalaLead;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface GalaLeadRepository extends JpaRepository<GalaLead, Long> {
    List<GalaLead> findAllByOrderByCreatedAtDesc();
    boolean existsByClaimId(String claimId);
}
