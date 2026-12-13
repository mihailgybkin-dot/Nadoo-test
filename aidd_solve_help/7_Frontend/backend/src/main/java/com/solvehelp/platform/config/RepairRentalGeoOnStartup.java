package com.solvehelp.platform.config;

import com.solvehelp.platform.service.ListingsService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * Одноразовая починка координат аренд при старте (app.repair-rental-geo-on-startup=true).
 */
@Component
@ConditionalOnProperty(name = "app.repair-rental-geo-on-startup", havingValue = "true")
public class RepairRentalGeoOnStartup implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(RepairRentalGeoOnStartup.class);

    private final ListingsService listingsService;

    public RepairRentalGeoOnStartup(ListingsService listingsService) {
        this.listingsService = listingsService;
    }

    @Override
    public void run(ApplicationArguments args) {
        int n = listingsService.repairRentalCoordinatesFromAddress();
        log.info("repair-rental-geo-on-startup: updated {} rental listings", n);
    }
}
