package com.minibanking.saving.repository;

import com.minibanking.saving.entity.SavingProduct;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface SavingProductRepository extends JpaRepository<SavingProduct, Long> {
    List<SavingProduct> findByActiveTrueOrderByTermMonthsAsc();
    boolean existsByTermMonths(Integer termMonths);
}
