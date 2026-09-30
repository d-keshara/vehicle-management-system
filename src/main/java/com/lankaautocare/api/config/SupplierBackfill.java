package com.lankaautocare.api.config;

import com.lankaautocare.api.service.SupplierService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

// Moves existing data onto the supplier master on startup: creates a
// Supplier for every SUPPLIER login and links old orders, returns and bills
// (which stored the supplier as free text) to it. Only touches rows that
// aren't linked yet, so it's safe to run on every start.
@Component
public class SupplierBackfill implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(SupplierBackfill.class);

    @Autowired
    private SupplierService supplierService;

    @Override
    public void run(ApplicationArguments args) {
        try {
            String summary = supplierService.backfill();
            if (summary != null) log.info(summary);
        } catch (RuntimeException e) {
            // Never block startup over the migration; it retries next start.
            log.error("Supplier backfill failed: {}", e.getMessage(), e);
        }
    }
}
