package com.bonbon.backend.marketplace.merchant.services.impl;

import com.bonbon.backend.marketplace.merchant.*;
import com.bonbon.backend.marketplace.merchant.services.*;

import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import com.bonbon.backend.marketplace.merchant.services.ShopNamesService;
import com.bonbon.backend.marketplace.merchant.repository.VendorRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class ShopNamesServiceImpl implements ShopNamesService {

    private final VendorRepository vendors;

    ShopNamesServiceImpl(VendorRepository vendors) {
        this.vendors = vendors;
    }

    @Override
    @Transactional(readOnly = true)
    public Map<UUID, String> names(Collection<UUID> vendorIds) {
        Map<UUID, String> result = new HashMap<>();
        if (!vendorIds.isEmpty()) {
            vendors.findAllById(vendorIds).forEach(v -> result.put(v.getId(), v.getName()));
        }
        return result;
    }
}
