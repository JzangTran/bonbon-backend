package com.bonbon.backend.marketplace.category.services;

import com.bonbon.backend.marketplace.category.services.*;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import com.bonbon.backend.marketplace.category.services.CategoryService;
import com.bonbon.backend.marketplace.category.DishCategoryCaseChanged;
import com.bonbon.backend.marketplace.category.services.DishCategoryModerationService;
import com.bonbon.backend.marketplace.category.DishCategoryGateway;
import com.bonbon.backend.marketplace.category.dto.ModerationRequests;
import com.bonbon.backend.marketplace.category.dto.ModerationViews;
import com.bonbon.backend.marketplace.category.entity.Category;
import com.bonbon.backend.marketplace.category.repository.CategoryRepository;
import com.bonbon.backend.shared.exception.BusinessException;
import com.bonbon.backend.shared.security.CurrentPrincipal;
import com.bonbon.backend.shared.settings.SystemSettingsService;

import com.bonbon.backend.marketplace.category.*;

import java.util.UUID;

/** Called by the menu when a seller edits a dish, so a seller who fixes the category closes the case about it. */
public interface DishCategoryModerationService {

    /**
     * The seller changed the dish's category in an ordinary edit: an open case that is RESTRICTED or AUTO_CORRECTED is closed as RESOLVED
     * (whatever category was chosen) and the restriction is lifted. An appeal in progress is left alone.
     */
    void sellerChangedCategory(UUID dishId, UUID newCategoryId, UUID sellerUserId);

    ModerationViews.Case flag(CurrentPrincipal admin, UUID dishId, ModerationRequests.Flag request);

    ModerationViews.Case reclassify(CurrentPrincipal admin, UUID dishId, ModerationRequests.Reclassify request);

    ModerationViews.Page list(String status, UUID vendorId, int page, int size);

    ModerationViews.Case get(UUID id);

    ModerationViews.Case decide(CurrentPrincipal admin, UUID id, ModerationRequests.Decide request);

    ModerationViews.ShopDishes dishesOf(UUID vendorId);

    ModerationViews.Page mine(CurrentPrincipal seller, String status, int page, int size);

    ModerationViews.Case mineOne(CurrentPrincipal seller, UUID id);

    ModerationViews.Case resolve(CurrentPrincipal seller, UUID id, UUID categoryId);

    ModerationViews.Case confirm(CurrentPrincipal seller, UUID id);

    ModerationViews.Case appeal(CurrentPrincipal seller, UUID id, ModerationRequests.Appeal request);

    int runDue(Instant now);
}
