package com.bonbon.backend.marketplace.merchant.services;

import com.bonbon.backend.marketplace.merchant.services.*;
import com.bonbon.backend.shared.exception.BusinessException;
import com.bonbon.backend.shared.security.CurrentPrincipal;
import com.bonbon.backend.marketplace.merchant.services.AutoReplyService;
import com.bonbon.backend.marketplace.merchant.dto.ShopProfileRequests;
import com.bonbon.backend.marketplace.merchant.entity.Vendor;

import com.bonbon.backend.marketplace.merchant.*;

import java.util.Optional;
import java.util.UUID;

/**
 * The message a shop sends by itself when a customer writes (configure-auto-reply.md). Messaging asks for it right after a customer's
 * message is saved and sends it once per unanswered streak.
 */
public interface AutoReplyService {

    /** The text to send for this shop, or empty when the shop turned it off. */
    Optional<String> autoReplyOf(UUID vendorId);

    ShopProfileRequests.AutoReply get(CurrentPrincipal owner);

    ShopProfileRequests.AutoReply update(CurrentPrincipal owner, ShopProfileRequests.AutoReply request);
}
