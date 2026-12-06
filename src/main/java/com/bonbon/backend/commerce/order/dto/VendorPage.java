package com.bonbon.backend.commerce.order.dto;

import java.util.List;

import com.bonbon.backend.marketplace.merchant.services.ShopCatalogService;
import io.swagger.v3.oas.annotations.media.Schema;

/** One page of shops in an area; {@code total} counts every match, not just this page. */
@Schema(name = "VendorPage")
public record VendorPage(List<ShopCatalogService.Shop> items, int page, int size, int total) {
}
