package com.joao_v_marques.dashboard_esg.shared.storage;

import org.springframework.data.jpa.repository.JpaRepository;

public interface StoredFileRepository extends JpaRepository<StoredFile, Integer> {
}
