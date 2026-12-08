package com.bonbon.backend.engagement.messaging.services;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.bonbon.backend.identity.authentication.services.UserNamesService;
import com.bonbon.backend.shared.exception.BusinessException;
import com.bonbon.backend.shared.ratelimit.RateLimiter;
import com.bonbon.backend.shared.security.CurrentPrincipal;
import com.bonbon.backend.shared.storage.ObjectStorage;
import com.bonbon.backend.shared.storage.ObjectStorage.Visibility;
import com.bonbon.backend.shared.storage.ValidatedFile;
import com.bonbon.backend.marketplace.merchant.services.AutoReplyService;
import com.bonbon.backend.marketplace.merchant.services.ShopNamesService;
import com.bonbon.backend.marketplace.merchant.services.ShopOrderingService;
import com.bonbon.backend.engagement.support.events.ConversationOpenedByAdmin;
import com.bonbon.backend.engagement.messaging.events.MessageSent;
import com.bonbon.backend.engagement.messaging.dto.ChatRequests;
import com.bonbon.backend.engagement.messaging.dto.ChatViews;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

/**
 * Chat between a customer and a shop (flows/messaging/send-message.md, view-conversation-list.md, view-conversation-history.md).
 * A caller is on one side: a customer, or the shop they own; every read and write is scoped to that side, so another
 * conversation is simply not found. The customer only ever sees "the shop", never a person on its side.
 */
@Service
public class ChatService {

    static final int MAX_TEXT = 1000;
    private static final long IMAGE_MAX_BYTES = 5L * 1024 * 1024;
    private static final Duration IMAGE_URL_TTL = Duration.ofMinutes(15);
    private static final int MAX_PAGE_SIZE = 100;

    private final JdbcClient jdbc;
    private final Clock clock;
    private final ShopOrderingService shops;
    private final ShopNamesService shopNames;
    private final UserNamesService userNames;
    private final ObjectStorage storage;
    private final RateLimiter limiter;
    private final ApplicationEventPublisher events;
    private final AutoReplyService autoReplies;
    private final MessageModerationService moderation;

    ChatService(JdbcClient jdbc, Clock clock, ShopOrderingService shops, ShopNamesService shopNames, UserNamesService userNames, ObjectStorage storage, RateLimiter limiter,
            ApplicationEventPublisher events, AutoReplyService autoReplies, MessageModerationService moderation) {
        this.autoReplies = autoReplies;
        this.moderation = moderation;
        this.jdbc = jdbc;
        this.clock = clock;
        this.shops = shops;
        this.shopNames = shopNames;
        this.userNames = userNames;
        this.storage = storage;
        this.limiter = limiter;
        this.events = events;
    }

    /** Which side of the conversations the caller speaks for: {@code id} is the customer's user id or the shop's vendor id. */
    private record Side(boolean shop, UUID id) {

        String name() {
            return shop ? "SHOP" : "CUSTOMER";
        }

        String other() {
            return shop ? "CUSTOMER" : "SHOP";
        }

        String column() {
            return shop ? "vendor_id" : "customer_id";
        }

        String readColumn() {
            return shop ? "shop_last_read_at" : "customer_last_read_at";
        }
    }

    private Side side(CurrentPrincipal caller) {
        return switch (caller.activeRole()) {
            case "CUSTOMER" -> new Side(false, caller.id());
            case "SELLER" -> new Side(true, shops.operatingVendorOwnedBy(caller.id())
                    .orElseThrow(() -> new BusinessException(HttpStatus.CONFLICT, "SHOP_NOT_APPROVED", "Bạn chưa có cửa hàng được duyệt.")));
            default -> throw new BusinessException(HttpStatus.FORBIDDEN, "NOT_A_PARTICIPANT", "Chỉ khách và cửa hàng mới trò chuyện được.");
        };
    }

    // --- conversations

    @Transactional(readOnly = true)
    public ChatViews.Page list(CurrentPrincipal caller, int page, int size) {
        if (page < 0 || size < 1 || size > MAX_PAGE_SIZE) {
            throw new BusinessException(HttpStatus.BAD_REQUEST, "INVALID_PAGE", "Trang hoặc kích thước trang không hợp lệ.");
        }
        Side side = side(caller);
        String unread = unreadSql(side);
        long total = jdbc.sql("select count(*) from conversations c where c." + side.column() + " = :me").param("me", side.id()).query(Long.class).single();
        long unreadCount = jdbc.sql("select count(*) from conversations c where c." + side.column() + " = :me and " + unread)
                .param("me", side.id()).query(Long.class).single();
        record Row(UUID id, UUID customerId, UUID vendorId, String text, boolean hasImage, String sender, Instant sentAt, boolean unread,
                boolean blockedByMe, boolean blockedByOther) {
        }
        List<Row> rows = jdbc.sql("""
                select c.id, c.customer_id, c.vendor_id, lm.text, lm.image_key is not null as has_image, lm.sender_type, lm.created_at, %s as unread,
                       %s
                from conversations c
                join lateral (select case when hidden_at is null then text end as text, case when hidden_at is null then image_key end as image_key, sender_type, created_at from messages m where m.conversation_id = c.id
                              order by m.created_at desc, m.id desc limit 1) lm on true
                where c.%s = :me
                order by c.last_message_at desc, c.id
                limit :limit offset :offset""".formatted(unread, blockSql(side), side.column()))
                .param("me", side.id()).param("limit", size).param("offset", (long) page * size)
                .query((rs, n) -> new Row(rs.getObject("id", UUID.class), rs.getObject("customer_id", UUID.class), rs.getObject("vendor_id", UUID.class),
                        rs.getString("text"), rs.getBoolean("has_image"), rs.getString("sender_type"), rs.getTimestamp("created_at").toInstant(),
                        rs.getBoolean("unread"), rs.getBoolean("blocked_by_me"), rs.getBoolean("blocked_by_other")))
                .list();
        Map<UUID, String> shopLabels = shopNames.names(rows.stream().map(Row::vendorId).distinct().toList());
        Map<UUID, String> customerLabels = userNames.names(rows.stream().map(Row::customerId).distinct().toList());
        List<ChatViews.Conversation> items = rows.stream()
                .map(r -> new ChatViews.Conversation(r.id(), r.vendorId(), shopLabels.getOrDefault(r.vendorId(), "Cửa hàng"),
                        customerLabels.getOrDefault(r.customerId(), "Khách"), new ChatViews.LastMessage(preview(r.text(), r.sender(), side), r.hasImage(), r.sender(), r.sentAt()),
                        r.unread(), r.blockedByMe(), r.blockedByOther()))
                .toList();
        return new ChatViews.Page(items, page, size, total, unreadCount);
    }

    /** The conversation between the calling customer and this shop, so the app can open it from the shop's screen. */
    @Transactional(readOnly = true)
    public ChatViews.Conversation withShop(CurrentPrincipal caller, UUID vendorId) {
        Side side = side(caller);
        if (side.shop()) {
            throw new BusinessException(HttpStatus.FORBIDDEN, "NOT_A_PARTICIPANT", "Chỉ khách mới mở cuộc trò chuyện với một cửa hàng.");
        }
        UUID id = jdbc.sql("select id from conversations where customer_id = :c and vendor_id = :v").param("c", side.id()).param("v", vendorId)
                .query(UUID.class).optional()
                .orElseThrow(() -> new BusinessException(HttpStatus.NOT_FOUND, "CONVERSATION_NOT_FOUND", "Bạn chưa nhắn tin với cửa hàng này."));
        return summary(side, id);
    }

    @Transactional(readOnly = true)
    public ChatViews.Messages messages(CurrentPrincipal caller, UUID conversationId, Instant before, int size) {
        if (size < 1 || size > MAX_PAGE_SIZE) {
            throw new BusinessException(HttpStatus.BAD_REQUEST, "INVALID_PAGE", "Kích thước trang không hợp lệ.");
        }
        Side side = side(caller);
        conversationOf(side, conversationId);
        List<ChatViews.Message> found = jdbc.sql(MESSAGE_SELECT + """
                where m.conversation_id = :c and (cast(:before as timestamptz) is null or m.created_at < :before)
                order by m.created_at desc, m.id desc limit :limit""")
                .param("c", conversationId).param("before", before == null ? null : Timestamp.from(before)).param("limit", size + 1)
                .query((rs, n) -> toMessage(rs, side)).list();
        boolean more = found.size() > size;
        List<ChatViews.Message> items = more ? new ArrayList<>(found.subList(0, size)) : found;
        return new ChatViews.Messages(items, more, more ? items.get(items.size() - 1).createdAt() : null);
    }

    @Transactional
    public void markRead(CurrentPrincipal caller, UUID conversationId) {
        Side side = side(caller);
        conversationOf(side, conversationId);
        jdbc.sql("update conversations set " + side.readColumn() + " = :now where id = :id").param("now", Timestamp.from(clock.instant()))
                .param("id", conversationId).update();
    }

    // --- sending

    /** A customer writes to a shop; the first message creates the conversation. */
    @Transactional
    public ChatViews.Message sendToShop(CurrentPrincipal caller, UUID vendorId, ChatRequests.Send request) {
        Side side = side(caller);
        if (side.shop()) {
            throw new BusinessException(HttpStatus.FORBIDDEN, "NOT_A_PARTICIPANT", "Cửa hàng trả lời trong cuộc trò chuyện sẵn có.");
        }
        if (shops.shop(vendorId).isEmpty()) {
            throw new BusinessException(HttpStatus.NOT_FOUND, "SHOP_NOT_FOUND", "Không tìm thấy cửa hàng.");
        }
        Instant now = clock.instant();
        jdbc.sql("""
                insert into conversations (id, customer_id, vendor_id, created_at, last_message_at) values (:id, :c, :v, :now, :now)
                on conflict (customer_id, vendor_id) do nothing""")
                .param("id", UUID.randomUUID()).param("c", side.id()).param("v", vendorId).param("now", Timestamp.from(now)).update();
        UUID conversationId = jdbc.sql("select id from conversations where customer_id = :c and vendor_id = :v").param("c", side.id()).param("v", vendorId)
                .query(UUID.class).single();
        return post(side, caller.id(), conversationId, request);
    }

    /** Either side writes into a conversation it already has. */
    @Transactional
    public ChatViews.Message send(CurrentPrincipal caller, UUID conversationId, ChatRequests.Send request) {
        Side side = side(caller);
        conversationOf(side, conversationId);
        return post(side, caller.id(), conversationId, request);
    }

    /** An image for a message that is about to be sent; the key goes into {@code imageKey}. */
    public ChatViews.Upload uploadImage(CurrentPrincipal caller, MultipartFile upload) {
        side(caller);
        if (!limiter.tryAcquire("chat-image:" + caller.id(), 30, Duration.ofHours(1))) {
            throw new BusinessException(HttpStatus.TOO_MANY_REQUESTS, "TOO_MANY_UPLOADS", "Tải ảnh quá nhiều lần, hãy thử lại sau.");
        }
        String key = storage.put(Visibility.PRIVATE, prefix(caller.id()), ValidatedFile.of(upload, ValidatedFile.IMAGES, IMAGE_MAX_BYTES));
        return new ChatViews.Upload(key, storage.signedUrl(key, IMAGE_URL_TTL));
    }

    // --- blocking (send-message.md "Blocking a conversation"): messaging only; ordering and order notifications are never affected

    @Transactional
    public ChatViews.Conversation block(CurrentPrincipal caller, UUID conversationId) {
        Side side = side(caller);
        conversationOf(side, conversationId);
        jdbc.sql("""
                insert into communication.conversation_blocks (conversation_id, blocked_by_side, blocked_by_user_id, created_at)
                values (:c, :side, :by, :now) on conflict do nothing""")
                .param("c", conversationId).param("side", side.name()).param("by", caller.id()).param("now", Timestamp.from(clock.instant())).update();
        return summary(side, conversationId);
    }

    @Transactional
    public ChatViews.Conversation unblock(CurrentPrincipal caller, UUID conversationId) {
        Side side = side(caller);
        conversationOf(side, conversationId);
        jdbc.sql("delete from communication.conversation_blocks where conversation_id = :c and blocked_by_side = :side")
                .param("c", conversationId).param("side", side.name()).update();
        return summary(side, conversationId);
    }

    // --- administrators (view-any-conversation.md): read only, and every opening is announced so it can be audited

    @Transactional(readOnly = true)
    public ChatViews.AdminConversation adminConversation(UUID conversationId) {
        return jdbc.sql("select id, customer_id, vendor_id, created_at, last_message_at from conversations where id = :id").param("id", conversationId)
                .query((rs, n) -> new ChatViews.AdminConversation(rs.getObject("id", UUID.class), rs.getObject("vendor_id", UUID.class),
                        shopNames.names(List.of(rs.getObject("vendor_id", UUID.class))).getOrDefault(rs.getObject("vendor_id", UUID.class), "Cửa hàng"),
                        rs.getObject("customer_id", UUID.class), userNames.names(List.of(rs.getObject("customer_id", UUID.class))).getOrDefault(rs.getObject("customer_id", UUID.class), "Khách"),
                        rs.getTimestamp("created_at").toInstant(), rs.getTimestamp("last_message_at").toInstant()))
                .optional().orElseThrow(() -> new BusinessException(HttpStatus.NOT_FOUND, "CONVERSATION_NOT_FOUND", "Không tìm thấy cuộc trò chuyện."));
    }

    /** Messages newest first, none of them "mine". Opening the first page is what gets audited. */
    @Transactional
    public ChatViews.Messages adminMessages(UUID adminId, UUID conversationId, Instant before, int size) {
        if (size < 1 || size > MAX_PAGE_SIZE) {
            throw new BusinessException(HttpStatus.BAD_REQUEST, "INVALID_PAGE", "Kích thước trang không hợp lệ.");
        }
        ChatViews.AdminConversation conversation = adminConversation(conversationId);
        if (before == null) {
            events.publishEvent(new ConversationOpenedByAdmin(adminId, conversationId, conversation.customerId(), conversation.vendorId(), clock.instant()));
        }
        List<ChatViews.Message> found = jdbc.sql(MESSAGE_SELECT + """
                where m.conversation_id = :c and (cast(:before as timestamptz) is null or m.created_at < :before)
                order by m.created_at desc, m.id desc limit :limit""")
                .param("c", conversationId).param("before", before == null ? null : Timestamp.from(before)).param("limit", size + 1)
                .query((rs, n) -> toMessage(rs, (String) null)).list();
        boolean more = found.size() > size;
        List<ChatViews.Message> items = more ? new ArrayList<>(found.subList(0, size)) : found;
        return new ChatViews.Messages(items, more, more ? items.get(items.size() - 1).createdAt() : null);
    }

    // --- internals

    private ChatViews.Message post(Side side, UUID senderId, UUID conversationId, ChatRequests.Send request) {
        String text = request == null || request.text() == null || request.text().isBlank() ? null : request.text().strip();
        String image = request == null || request.imageKey() == null || request.imageKey().isBlank() ? null : request.imageKey();
        if (text == null && image == null) {
            throw new BusinessException(HttpStatus.BAD_REQUEST, "MESSAGE_EMPTY", "Tin nhắn cần có chữ hoặc ảnh.");
        }
        if (text != null && text.length() > MAX_TEXT) {
            throw new BusinessException(HttpStatus.BAD_REQUEST, "MESSAGE_TOO_LONG", "Tin nhắn tối đa " + MAX_TEXT + " ký tự.");
        }
        if (image != null && !image.startsWith(prefix(senderId) + "/")) {
            throw new BusinessException(HttpStatus.BAD_REQUEST, "IMAGE_INVALID", "Ảnh không hợp lệ; hãy tải ảnh lên trước khi gửi.");
        }
        UUID replyTo = request == null ? null : request.replyToMessageId();
        if (replyTo != null && jdbc.sql("select count(*) from messages where id = :m and conversation_id = :c").param("m", replyTo).param("c", conversationId)
                .query(Long.class).single() == 0) {
            throw new BusinessException(HttpStatus.BAD_REQUEST, "REPLY_NOT_FOUND", "Tin nhắn được trả lời không thuộc cuộc trò chuyện này.");
        }
        UUID customerId = jdbc.sql("select customer_id from conversations where id = :id").param("id", conversationId).query(UUID.class).single();
        UUID vendorId = jdbc.sql("select vendor_id from conversations where id = :id").param("id", conversationId).query(UUID.class).single();
        if (!side.shop() && shops.shop(vendorId).isEmpty()) {
            throw new BusinessException(HttpStatus.CONFLICT, "SHOP_UNAVAILABLE", "Cửa hàng hiện không nhận tin nhắn.");
        }
        moderation.restrictedUntil(senderId).ifPresent(until -> {
            throw new BusinessException(HttpStatus.FORBIDDEN, "MESSAGING_RESTRICTED",
                    "Bạn tạm thời không gửi được tin nhắn do vi phạm quy định, tới " + until + ".").withProperty("until", until);
        });
        List<String> blockers = jdbc.sql("select blocked_by_side from communication.conversation_blocks where conversation_id = :c")
                .param("c", conversationId).query(String.class).list();
        if (blockers.contains(side.name())) {
            throw new BusinessException(HttpStatus.CONFLICT, "CONVERSATION_BLOCKED_BY_YOU", "Bạn đã chặn cuộc trò chuyện này. Bỏ chặn để gửi tin.");
        }
        if (blockers.contains(side.other())) {
            throw new BusinessException(HttpStatus.CONFLICT, "CONVERSATION_BLOCKED", "Bên kia đã đóng cuộc trò chuyện này.");
        }
        if (!limiter.tryAcquire("chat-send:" + senderId, 30, Duration.ofMinutes(1))) {
            throw new BusinessException(HttpStatus.TOO_MANY_REQUESTS, "TOO_MANY_MESSAGES", "Bạn gửi quá nhanh, hãy thử lại sau ít phút.");
        }
        UUID id = UUID.randomUUID();
        Timestamp now = Timestamp.from(clock.instant());
        jdbc.sql("""
                insert into messages (id, conversation_id, sender_type, sender_id, text, image_key, reply_to_message_id, created_at)
                values (:id, :c, :type, :sender, :text, :image, :reply, :now)""")
                .param("id", id).param("c", conversationId).param("type", side.name()).param("sender", senderId).param("text", text)
                .param("image", image).param("reply", replyTo).param("now", now).update();
        // a real message from the shop ends the customer's unanswered streak, so the next customer message may be auto-answered again
        jdbc.sql("update conversations set last_message_at = :now, " + side.readColumn() + " = :now"
                        + (side.shop() ? ", auto_reply_pending_reset = false" : "") + " where id = :id").param("now", now)
                .param("id", conversationId).update();
        events.publishEvent(new MessageSent(id, conversationId, customerId, vendorId, side.name(), now.toInstant()));
        if (!side.shop()) {
            autoReply(conversationId, customerId, vendorId, now.toInstant());
        }
        return jdbc.sql(MESSAGE_SELECT + "where m.id = :id").param("id", id).query((rs, n) -> toMessage(rs, side)).single();
    }

    /**
     * Once per unanswered streak (configure-auto-reply.md): in the same transaction as the customer's message, so a second message cannot
     * race past the check. The customer sees it as the shop's message with an auto-reply mark; the audit actor is the system.
     */
    private void autoReply(UUID conversationId, UUID customerId, UUID vendorId, Instant after) {
        int claimed = jdbc.sql("update conversations set auto_reply_pending_reset = true where id = :id and not auto_reply_pending_reset")
                .param("id", conversationId).update();
        if (claimed == 0) {
            return;
        }
        String text = autoReplies.autoReplyOf(vendorId).orElse(null);
        UUID owner = shops.ownerOf(vendorId).orElse(null);
        if (text == null || owner == null) {
            jdbc.sql("update conversations set auto_reply_pending_reset = false where id = :id").param("id", conversationId).update();
            return;
        }
        UUID id = UUID.randomUUID();
        Timestamp at = Timestamp.from(after.plusMillis(1));
        jdbc.sql("""
                insert into messages (id, conversation_id, sender_type, sender_id, text, created_at, is_auto_reply)
                values (:id, :c, 'SHOP', :sender, :text, :at, true)""")
                .param("id", id).param("c", conversationId).param("sender", owner).param("text", text).param("at", at).update();
        jdbc.sql("update conversations set last_message_at = :at where id = :id").param("at", at).param("id", conversationId).update();
        events.publishEvent(new MessageSent(id, conversationId, customerId, vendorId, "SHOP", at.toInstant()));
    }

    private void conversationOf(Side side, UUID conversationId) {
        long found = jdbc.sql("select count(*) from conversations where id = :id and " + side.column() + " = :me").param("id", conversationId)
                .param("me", side.id()).query(Long.class).single();
        if (found == 0) {
            throw new BusinessException(HttpStatus.NOT_FOUND, "CONVERSATION_NOT_FOUND", "Không tìm thấy cuộc trò chuyện.");
        }
    }

    private ChatViews.Conversation summary(Side side, UUID conversationId) {
        String unread = unreadSql(side);
        record Row(UUID customerId, UUID vendorId, String text, boolean hasImage, String sender, Instant sentAt, boolean unread, boolean blockedByMe,
                boolean blockedByOther) {
        }
        Row r = jdbc.sql("""
                select c.customer_id, c.vendor_id, lm.text, lm.image_key is not null as has_image, lm.sender_type, lm.created_at, %s as unread, %s
                from conversations c
                join lateral (select case when hidden_at is null then text end as text, case when hidden_at is null then image_key end as image_key, sender_type, created_at from messages m where m.conversation_id = c.id
                              order by m.created_at desc, m.id desc limit 1) lm on true
                where c.id = :id""".formatted(unread, blockSql(side))).param("id", conversationId)
                .query((rs, n) -> new Row(rs.getObject("customer_id", UUID.class), rs.getObject("vendor_id", UUID.class), rs.getString("text"),
                        rs.getBoolean("has_image"), rs.getString("sender_type"), rs.getTimestamp("created_at").toInstant(), rs.getBoolean("unread"),
                        rs.getBoolean("blocked_by_me"), rs.getBoolean("blocked_by_other")))
                .single();
        String shop = shopNames.names(List.of(r.vendorId())).getOrDefault(r.vendorId(), "Cửa hàng");
        String customer = userNames.names(List.of(r.customerId())).getOrDefault(r.customerId(), "Khách");
        return new ChatViews.Conversation(conversationId, r.vendorId(), shop, customer,
                new ChatViews.LastMessage(preview(r.text(), r.sender(), side), r.hasImage(), r.sender(), r.sentAt()), r.unread(), r.blockedByMe(),
                r.blockedByOther());
    }

    private static String blockSql(Side side) {
        return "exists (select 1 from communication.conversation_blocks b where b.conversation_id = c.id and b.blocked_by_side = '" + side.name()
                + "') as blocked_by_me, exists (select 1 from communication.conversation_blocks b where b.conversation_id = c.id and b.blocked_by_side = '"
                + side.other() + "') as blocked_by_other";
    }

    /** The list preview as the caller reads it: the other side's words masked like in the conversation. */
    private String preview(String text, String sender, Side side) {
        return sender != null && !sender.equals(side.name()) ? moderation.mask(text) : text;
    }

    private static String unreadSql(Side side) {
        return "exists (select 1 from messages u where u.conversation_id = c.id and u.sender_type = '" + side.other() + "' and u.created_at > coalesce(c."
                + side.readColumn() + ", cast('1970-01-01' as timestamptz)))";
    }

    private static final String MESSAGE_SELECT = """
            select m.id, m.conversation_id, m.sender_type, m.text, m.image_key, m.created_at, m.is_auto_reply, m.hidden_at is not null as removed,
                   r.id as reply_id, case when r.hidden_at is null then r.text end as reply_text, (r.image_key is not null and r.hidden_at is null) as reply_has_image, r.sender_type as reply_sender
            from messages m left join messages r on r.id = m.reply_to_message_id
            """;

    private ChatViews.Message toMessage(java.sql.ResultSet rs, Side side) throws java.sql.SQLException {
        return toMessage(rs, side.name());
    }

    /** {@code mine} is the sender side the caller speaks for, or null when the caller is on neither (an administrator). */
    private ChatViews.Message toMessage(java.sql.ResultSet rs, String mine) throws java.sql.SQLException {
        String sender = rs.getString("sender_type");
        boolean removed = rs.getBoolean("removed");
        // a participant never sees a removed message; the other side reads listed words as ***
        boolean participant = mine != null;
        String text = participant && removed ? null : rs.getString("text");
        if (participant && !sender.equals(mine)) {
            text = moderation.mask(text);
        }
        String image = participant && removed ? null : rs.getString("image_key");
        ChatViews.Reply reply = rs.getObject("reply_id", UUID.class) == null ? null
                : new ChatViews.Reply(rs.getObject("reply_id", UUID.class), rs.getString("reply_text"), rs.getBoolean("reply_has_image"), rs.getString("reply_sender"));
        return new ChatViews.Message(rs.getObject("id", UUID.class), rs.getObject("conversation_id", UUID.class), sender, sender.equals(mine),
                text, image == null ? null : storage.signedUrl(image, IMAGE_URL_TTL), reply, rs.getTimestamp("created_at").toInstant(),
                rs.getBoolean("is_auto_reply"), removed);
    }

    private static String prefix(UUID userId) {
        return "chat/" + userId;
    }
}
