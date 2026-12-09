package com.bonbon.backend.commerce.grouporder.services;

import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import com.bonbon.backend.commerce.grouporder.dto.GroupCartRequests;
import com.bonbon.backend.commerce.grouporder.dto.GroupCartViews;
import com.bonbon.backend.commerce.grouporder.events.GroupCartChanged;
import com.bonbon.backend.commerce.grouporder.repository.GroupCartRepository;
import com.bonbon.backend.commerce.grouporder.repository.GroupCartRepository.Cart;
import com.bonbon.backend.commerce.order.dto.OrderRequests;
import com.bonbon.backend.commerce.order.dto.OrderViews;
import com.bonbon.backend.commerce.order.services.OrderService;
import com.bonbon.backend.commerce.order.services.ReviewerNames;
import com.bonbon.backend.identity.authentication.services.AccountLinks;
import com.bonbon.backend.identity.authentication.services.UserNamesService;
import com.bonbon.backend.marketplace.merchant.services.ShopOrderingService;
import com.bonbon.backend.marketplace.merchant.services.ShopOrderingService.OrderableDish;
import com.bonbon.backend.marketplace.merchant.services.ShopOrderingService.OrderableShop;
import com.bonbon.backend.shared.exception.BusinessException;
import com.bonbon.backend.shared.security.CurrentPrincipal;
import com.bonbon.backend.shared.web.ClientContext;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The shared cart of a group order (group-order.md). Members change only their own lines while the cart is open; the host decides when
 * it is locked and places it as one order. Prices and availability are read live and checked again when the order is placed.
 */
@Service
public class GroupCartService {

    static final int MAX_HOSTED = 3;
    static final int MAX_JOINED = 5;
    static final int MAX_LINES_PER_MEMBER = 20;
    static final int CROWDED_FROM = 10;
    private static final String ALPHABET = "ABCDEFGHJKMNPQRSTUVWXYZ23456789";
    private static final SecureRandom RANDOM = new SecureRandom();

    private final GroupCartRepository carts;
    private final ShopOrderingService shops;
    private final OrderService orders;
    private final UserNamesService names;
    private final AccountLinks accounts;
    private final ApplicationEventPublisher events;
    private final String webUrl;
    private final TransactionTemplate tx;

    GroupCartService(GroupCartRepository carts, ShopOrderingService shops, OrderService orders, UserNamesService names, AccountLinks accounts,
            ApplicationEventPublisher events, PlatformTransactionManager transactions, @Value("${bonbon.app.web-url}") String webUrl) {
        this.tx = new TransactionTemplate(transactions);
        this.carts = carts;
        this.shops = shops;
        this.orders = orders;
        this.names = names;
        this.accounts = accounts;
        this.events = events;
        this.webUrl = webUrl;
    }

    // --- create, join, read

    @Transactional
    public GroupCartViews.Created create(UUID hostId, GroupCartRequests.Create req) {
        Instant now = Instant.now();
        OrderableShop shop = shops.shop(req.vendorId())
                .orElseThrow(() -> BusinessException.notFound("VENDOR_NOT_FOUND", "Không tìm thấy quán."));
        if (accounts.samePerson(shop.ownerUserId(), hostId)) {
            throw BusinessException.conflict("CANNOT_ORDER_OWN_SHOP", "Bạn không thể đặt món từ quán của chính mình.");
        }
        if (req.closesAt() != null && !req.closesAt().isAfter(now)) {
            throw new BusinessException(org.springframework.http.HttpStatus.BAD_REQUEST, "DEADLINE_IN_PAST", "Giờ chốt phải ở sau thời điểm hiện tại.");
        }
        if (carts.openCartsHostedBy(hostId) >= MAX_HOSTED) {
            throw BusinessException.conflict("TOO_MANY_OPEN_CARTS", "Bạn đang tạo " + MAX_HOSTED + " giỏ nhóm chưa xong. Hãy đặt hoặc huỷ bớt một giỏ.");
        }
        UUID id = UUID.randomUUID();
        String code = newCode();
        carts.insert(new Cart(id, hostId, shop.id(), shop.name(), code, "OPEN", req.closesAt(), null, now), now);
        carts.addMember(id, hostId, nameOf(hostId), now);
        return new GroupCartViews.Created(id, code, webUrl + "/g/" + code);
    }

    /** Joins by code. A wrong code and a cart that never existed look the same, so codes cannot be probed. */
    @Transactional
    public GroupCartViews.Cart join(UUID customerId, String code) {
        Cart cart = carts.findByCode(code == null ? "" : code.strip().toUpperCase())
                .orElseThrow(() -> BusinessException.notFound("CART_NOT_FOUND", "Không tìm thấy giỏ nhóm với mã này."));
        cart = carts.findForUpdate(cart.id()).orElseThrow();
        if (carts.isMember(cart.id(), customerId)) {
            return view(cart, customerId);
        }
        if (!cart.status().equals("OPEN")) {
            throw BusinessException.conflict("CART_CLOSED", "Giỏ nhóm này đã chốt hoặc đã đóng, không thể vào thêm.");
        }
        if (shops.ownerOf(cart.vendorId()).map(owner -> accounts.samePerson(owner, customerId)).orElse(false)) {
            throw BusinessException.conflict("CANNOT_ORDER_OWN_SHOP", "Bạn không thể đặt món từ quán của chính mình.");
        }
        if (carts.openCartsJoinedBy(customerId) >= MAX_JOINED) {
            throw BusinessException.conflict("TOO_MANY_JOINED_CARTS", "Bạn đang ở trong " + MAX_JOINED + " giỏ nhóm. Hãy rời bớt một giỏ rồi vào thêm.");
        }
        Instant now = Instant.now();
        carts.addMember(cart.id(), customerId, nameOf(customerId), now);
        carts.touch(cart.id(), now);
        List<UUID> everyone = recipients(cart.id(), customerId);
        events.publishEvent(new GroupCartChanged(cart.id(), "members", everyone, null, null));
        return view(cart, customerId);
    }

    @Transactional(readOnly = true)
    public GroupCartViews.Cart get(UUID customerId, UUID cartId) {
        Cart cart = member(cartId, customerId);
        return view(cart, customerId);
    }

    @Transactional(readOnly = true)
    public List<GroupCartViews.Summary> mine(UUID customerId) {
        return carts.mine(customerId).stream().map(c -> new GroupCartViews.Summary(c.id(), c.status(), c.vendorName(), c.hostId().equals(customerId),
                carts.members(c.id()).size(), c.closesAt(), c.orderId())).toList();
    }

    // --- lines

    @Transactional
    public GroupCartViews.Cart addItem(UUID customerId, UUID cartId, GroupCartRequests.Item req) {
        Cart cart = openCart(cartId, customerId);
        if (carts.countItemsOf(cartId, customerId) >= MAX_LINES_PER_MEMBER) {
            throw BusinessException.conflict("TOO_MANY_LINES", "Mỗi người chọn tối đa " + MAX_LINES_PER_MEMBER + " món trong một giỏ nhóm.");
        }
        List<UUID> options = req.optionIds() == null ? List.of() : req.optionIds();
        checkLine(cart, req.menuItemId(), req.quantity(), options, req.note());
        Instant now = Instant.now();
        carts.insertItem(UUID.randomUUID(), cartId, customerId, req.menuItemId(), req.quantity(), options, blankToNull(req.note()), now);
        carts.touch(cartId, now);
        events.publishEvent(new GroupCartChanged(cartId, "items", recipients(cartId, customerId), null, null));
        return view(cart, customerId);
    }

    @Transactional
    public GroupCartViews.Cart updateItem(UUID customerId, UUID cartId, UUID itemId, GroupCartRequests.Item req) {
        Cart cart = openCart(cartId, customerId);
        var item = carts.item(cartId, itemId).filter(i -> i.memberId().equals(customerId))
                .orElseThrow(() -> BusinessException.notFound("ITEM_NOT_FOUND", "Không tìm thấy món này trong giỏ của bạn."));
        // no `optionIds` in the body keeps the options as they are (a quantity change needs not send them again)
        List<UUID> options = req.optionIds() == null ? item.optionIds() : req.optionIds();
        checkLine(cart, item.menuItemId(), req.quantity(), options, req.note());
        carts.updateItem(itemId, req.quantity(), options, blankToNull(req.note()));
        carts.touch(cartId, Instant.now());
        events.publishEvent(new GroupCartChanged(cartId, "items", recipients(cartId, customerId), null, null));
        return view(cart, customerId);
    }

    /** A member removes their own line; the host may remove anybody's. */
    @Transactional
    public GroupCartViews.Cart removeItem(UUID customerId, UUID cartId, UUID itemId) {
        Cart cart = openCart(cartId, customerId);
        var item = carts.item(cartId, itemId).filter(i -> i.memberId().equals(customerId) || cart.hostId().equals(customerId))
                .orElseThrow(() -> BusinessException.notFound("ITEM_NOT_FOUND", "Không tìm thấy món này trong giỏ."));
        carts.deleteItem(item.id());
        carts.touch(cartId, Instant.now());
        events.publishEvent(new GroupCartChanged(cartId, "items", recipients(cartId, customerId), null, null));
        return view(cart, customerId);
    }

    // --- host controls

    @Transactional
    public GroupCartViews.Cart setDeadline(UUID hostId, UUID cartId, Instant closesAt) {
        Cart cart = hostCart(cartId, hostId);
        if (!cart.status().equals("OPEN")) {
            throw BusinessException.conflict("CART_NOT_OPEN", "Chỉ đổi giờ chốt được khi giỏ còn mở.");
        }
        if (closesAt != null && !closesAt.isAfter(Instant.now())) {
            throw new BusinessException(org.springframework.http.HttpStatus.BAD_REQUEST, "DEADLINE_IN_PAST", "Giờ chốt phải ở sau thời điểm hiện tại.");
        }
        carts.setClosesAt(cartId, closesAt, Instant.now());
        events.publishEvent(new GroupCartChanged(cartId, "status", recipients(cartId, hostId), null, null));
        return view(carts.find(cartId).orElseThrow(), hostId);
    }

    @Transactional
    public GroupCartViews.Cart lock(UUID hostId, UUID cartId) {
        Cart cart = hostCart(cartId, hostId);
        if (!cart.status().equals("OPEN")) {
            throw BusinessException.conflict("CART_NOT_OPEN", "Giỏ không còn ở trạng thái mở.");
        }
        lockCart(cart, "Giỏ nhóm tại " + cart.vendorName() + " đã chốt", "Người tạo đã chốt giỏ, bạn không thể sửa món nữa.");
        return view(carts.find(cartId).orElseThrow(), hostId);
    }

    /** Opens a locked cart again; a deadline that has already passed is cleared (the host may set a new one afterwards). */
    @Transactional
    public GroupCartViews.Cart reopen(UUID hostId, UUID cartId) {
        Cart cart = hostCart(cartId, hostId);
        if (!cart.status().equals("LOCKED")) {
            throw BusinessException.conflict("CART_NOT_LOCKED", "Chỉ mở lại được giỏ đã chốt.");
        }
        Instant now = Instant.now();
        if (cart.closesAt() != null && !cart.closesAt().isAfter(now)) {
            carts.setClosesAt(cartId, null, now);
        }
        carts.setStatus(cartId, "OPEN", now);
        events.publishEvent(new GroupCartChanged(cartId, "status", recipients(cartId, hostId), "Giỏ nhóm tại " + cart.vendorName() + " đã mở lại",
                "Bạn có thể chọn hoặc sửa món tiếp."));
        return view(carts.find(cartId).orElseThrow(), hostId);
    }

    @Transactional
    public GroupCartViews.Cart rotateCode(UUID hostId, UUID cartId) {
        Cart cart = hostCart(cartId, hostId);
        if (!cart.status().equals("OPEN")) {
            throw BusinessException.conflict("CART_NOT_OPEN", "Chỉ đổi mã được khi giỏ còn mở.");
        }
        carts.setCode(cartId, newCode());
        return view(carts.find(cartId).orElseThrow(), hostId);
    }

    @Transactional
    public void leave(UUID customerId, UUID cartId) {
        Cart cart = openCart(cartId, customerId);
        if (cart.hostId().equals(customerId)) {
            throw BusinessException.conflict("HOST_CANNOT_LEAVE", "Người tạo không rời giỏ được, hãy huỷ giỏ nếu không đặt nữa.");
        }
        carts.removeMember(cartId, customerId);
        carts.touch(cartId, Instant.now());
        events.publishEvent(new GroupCartChanged(cartId, "members", recipients(cartId, customerId), null, null));
    }

    @Transactional
    public GroupCartViews.Cart removeMember(UUID hostId, UUID cartId, UUID memberId) {
        Cart cart = hostCart(cartId, hostId);
        if (!cart.status().equals("OPEN") && !cart.status().equals("LOCKED")) {
            throw BusinessException.conflict("CART_CLOSED", "Giỏ nhóm đã đóng.");
        }
        if (memberId.equals(hostId) || !carts.isMember(cartId, memberId)) {
            throw BusinessException.notFound("MEMBER_NOT_FOUND", "Không tìm thấy thành viên này.");
        }
        carts.removeMember(cartId, memberId);
        carts.touch(cartId, Instant.now());
        List<UUID> rest = recipients(cartId, hostId);
        events.publishEvent(new GroupCartChanged(cartId, "members", rest, null, null));
        events.publishEvent(new GroupCartChanged(cartId, "members", List.of(memberId), "Bạn đã bị mời ra khỏi giỏ nhóm",
                "Người tạo đã xoá bạn khỏi giỏ nhóm tại " + cart.vendorName() + "."));
        return view(cart, hostId);
    }

    @Transactional
    public GroupCartViews.Cart cancel(UUID hostId, UUID cartId) {
        Cart cart = hostCart(cartId, hostId);
        if (!cart.status().equals("OPEN") && !cart.status().equals("LOCKED")) {
            throw BusinessException.conflict("CART_CLOSED", "Giỏ nhóm đã đặt hoặc đã đóng.");
        }
        carts.setStatus(cartId, "CANCELLED", Instant.now());
        events.publishEvent(new GroupCartChanged(cartId, "status", recipients(cartId, hostId), "Giỏ nhóm tại " + cart.vendorName() + " đã bị huỷ",
                "Người tạo đã huỷ giỏ, sẽ không có đơn nào được đặt."));
        return view(carts.find(cartId).orElseThrow(), hostId);
    }

    // --- placing

    /**
     * The host places the cart as one order. The cart is locked first so nobody changes it meanwhile; when the order cannot be placed it goes
     * back to how it was. A retry with the same key returns the same order.
     */
    public OrderService.Placed place(CurrentPrincipal host, UUID cartId, String idempotencyKey, GroupCartRequests.Place req, ClientContext client,
            String userAgent) {
        Prepared prepared = tx.execute(status -> prepare(host.id(), cartId));
        if (prepared.alreadyPlaced() != null) {
            return new OrderService.Placed(orders.get(host.id(), prepared.alreadyPlaced()), false);
        }
        OrderService.Placed placed;
        try {
            placed = orders.placeGroup(host, idempotencyKey, cartId, prepared.cart().vendorId(), req.addressId(), req.paymentMethod(),
                    req.note(), req.voucherCode(), prepared.lines(), client, userAgent);
        } catch (RuntimeException e) {
            tx.executeWithoutResult(status -> release(cartId, prepared.reopen()));
            throw e;
        }
        tx.executeWithoutResult(status -> finish(cartId, placed.order().id(), prepared.cart().vendorName(), placed.order().number(), host.id()));
        return placed;
    }

    private record Prepared(Cart cart, List<OrderService.GroupLine> lines, boolean reopen, UUID alreadyPlaced) {
    }

    Prepared prepare(UUID hostId, UUID cartId) {
        Cart cart = carts.findForUpdate(cartId).filter(c -> carts.isMember(c.id(), hostId) && c.hostId().equals(hostId))
                .orElseThrow(() -> BusinessException.notFound("CART_NOT_FOUND", "Không tìm thấy giỏ nhóm."));
        if (cart.status().equals("PLACED") && cart.orderId() != null) {
            return new Prepared(cart, List.of(), false, cart.orderId());
        }
        if (!cart.status().equals("OPEN") && !cart.status().equals("LOCKED")) {
            throw BusinessException.conflict("CART_CLOSED", "Giỏ nhóm đã đặt hoặc đã đóng.");
        }
        List<GroupCartRepository.ItemRow> items = carts.items(cartId);
        if (items.isEmpty()) {
            throw BusinessException.conflict("CART_EMPTY", "Giỏ nhóm chưa có món nào.");
        }
        Map<UUID, String> memberNames = carts.members(cartId).stream().collect(Collectors.toMap(GroupCartRepository.Member::customerId,
                GroupCartRepository.Member::name, (a, b) -> a, LinkedHashMap::new));
        List<OrderService.GroupLine> lines = items.stream().map(i -> new OrderService.GroupLine(
                new OrderRequests.Line(i.menuItemId(), i.quantity(), i.optionIds(), i.note()), i.memberId(),
                memberNames.getOrDefault(i.memberId(), "Khách"))).toList();
        boolean wasOpen = cart.status().equals("OPEN");
        if (wasOpen) {
            carts.setStatus(cartId, "LOCKED", Instant.now());
        }
        return new Prepared(cart, lines, wasOpen, null);
    }

    void finish(UUID cartId, UUID orderId, String vendorName, long number, UUID hostId) {
        carts.markPlaced(cartId, orderId, Instant.now());
        events.publishEvent(new GroupCartChanged(cartId, "status", recipients(cartId, hostId), "Đơn nhóm tại " + vendorName + " đã được đặt",
                "Người tạo đã đặt đơn " + number + ". Bạn có thể theo dõi đơn và xem phần của mình."));
    }

    void release(UUID cartId, boolean reopen) {
        if (reopen) {
            carts.setStatus(cartId, "OPEN", Instant.now());
        }
    }

    // --- timers (called by the job, and by tests with a time of their own)

    /** Locks carts whose deadline has passed and expires those nobody touched for a day. Returns how many changed. */
    @Transactional
    public int runTimers(Instant now) {
        int changed = 0;
        for (UUID id : carts.dueToLock(now)) {
            Cart cart = carts.findForUpdate(id).orElse(null);
            if (cart != null && cart.status().equals("OPEN")) {
                lockCart(cart, "Giỏ nhóm tại " + cart.vendorName() + " đã đến giờ chốt", "Giỏ đã tự chốt, người tạo có thể đặt hoặc mở lại.");
                changed++;
            }
        }
        for (UUID id : carts.idleSince(now.minus(Duration.ofHours(24)))) {
            Cart cart = carts.findForUpdate(id).orElse(null);
            if (cart != null && (cart.status().equals("OPEN") || cart.status().equals("LOCKED"))) {
                carts.setStatus(id, "EXPIRED", now);
                events.publishEvent(new GroupCartChanged(id, "status", recipients(id, null), "Giỏ nhóm tại " + cart.vendorName() + " đã hết hạn",
                        "Giỏ không có thay đổi nào trong 24 giờ nên đã đóng."));
                changed++;
            }
        }
        return changed;
    }

    // --- helpers

    private void lockCart(Cart cart, String title, String body) {
        carts.setStatus(cart.id(), "LOCKED", Instant.now());
        events.publishEvent(new GroupCartChanged(cart.id(), "status", recipients(cart.id(), null), title, body));
    }

    /** The cart, if the caller is in it; anyone else gets the same answer as for a cart that does not exist. */
    private Cart member(UUID cartId, UUID customerId) {
        return carts.find(cartId).filter(c -> carts.isMember(c.id(), customerId))
                .orElseThrow(() -> BusinessException.notFound("CART_NOT_FOUND", "Không tìm thấy giỏ nhóm."));
    }

    /** The cart locked for this change, which must be one a member makes while it is open. */
    private Cart openCart(UUID cartId, UUID customerId) {
        member(cartId, customerId);
        Cart cart = carts.findForUpdate(cartId).orElseThrow();
        if (!cart.status().equals("OPEN")) {
            throw BusinessException.conflict("CART_NOT_OPEN", "Giỏ nhóm đã chốt hoặc đã đóng, không sửa món được nữa.");
        }
        return cart;
    }

    private Cart hostCart(UUID cartId, UUID hostId) {
        Cart cart = member(cartId, hostId);
        if (!cart.hostId().equals(hostId)) {
            throw new BusinessException(org.springframework.http.HttpStatus.FORBIDDEN, "NOT_CART_HOST", "Chỉ người tạo giỏ mới làm được việc này.");
        }
        return carts.findForUpdate(cartId).orElseThrow();
    }

    private void checkLine(Cart cart, UUID menuItemId, int quantity, List<UUID> options, String note) {
        Map<UUID, OrderableDish> dishes = shops.dishes(cart.vendorId(), Set.of(menuItemId));
        OrderableDish dish = dishes.get(menuItemId);
        if (dish == null) {
            throw new BusinessException(org.springframework.http.HttpStatus.CONFLICT, "ITEM_UNAVAILABLE", "Món này không có ở quán của giỏ nhóm.")
                    .withProperty("menuItemId", menuItemId);
        }
        orders.quote(dish, new OrderRequests.Line(menuItemId, quantity, options, note));
    }

    /** Everyone in the cart except {@code except} (the one who made the change already knows). */
    private List<UUID> recipients(UUID cartId, UUID except) {
        return carts.members(cartId).stream().map(GroupCartRepository.Member::customerId).filter(id -> !id.equals(except)).toList();
    }

    private String nameOf(UUID customerId) {
        return ReviewerNames.shorten(names.names(List.of(customerId)).get(customerId));
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.strip();
    }

    private static String newCode() {
        StringBuilder sb = new StringBuilder(8);
        for (int i = 0; i < 8; i++) {
            sb.append(ALPHABET.charAt(RANDOM.nextInt(ALPHABET.length())));
        }
        return sb.toString();
    }

    private GroupCartViews.Cart view(Cart cart, UUID viewerId) {
        var members = carts.members(cart.id());
        var items = carts.items(cart.id());
        Map<UUID, OrderableDish> dishes = shops.dishes(cart.vendorId(), items.stream().map(GroupCartRepository.ItemRow::menuItemId).collect(Collectors.toSet()));
        List<GroupCartViews.Item> lines = new ArrayList<>();
        Map<UUID, Integer> perMember = new LinkedHashMap<>();
        boolean problems = false;
        int total = 0;
        for (var i : items) {
            OrderableDish dish = dishes.get(i.menuItemId());
            String name = dish == null ? "Món đã ngưng bán" : dish.name();
            int unit = 0;
            List<OrderViews.Option> options = List.of();
            boolean ok = false;
            if (dish != null) {
                unit = dish.price();
                try {
                    var q = orders.quote(dish, new OrderRequests.Line(i.menuItemId(), i.quantity(), i.optionIds(), i.note()));
                    unit = q.unitPrice();
                    options = q.options();
                    ok = true;
                } catch (BusinessException e) {
                    ok = false;
                }
            }
            problems |= !ok;
            int line = unit * i.quantity();
            if (ok) {
                total += line;
                perMember.merge(i.memberId(), line, Integer::sum);
            }
            lines.add(new GroupCartViews.Item(i.id(), i.memberId(), i.menuItemId(), name, i.quantity(), unit, line, i.note(), options, ok));
        }
        var shop = shops.shop(cart.vendorId());
        boolean host = cart.hostId().equals(viewerId);
        return new GroupCartViews.Cart(cart.id(), cart.status(), host ? cart.code() : null,
                new GroupCartViews.Shop(cart.vendorId(), shop.map(OrderableShop::name).orElse(cart.vendorName()), shop.map(OrderableShop::open).orElse(false)),
                cart.hostId(), host, cart.closesAt(), cart.orderId(),
                members.stream().map(m -> new GroupCartViews.Member(m.customerId(), m.name(), m.customerId().equals(cart.hostId()),
                        perMember.getOrDefault(m.customerId(), 0))).toList(),
                lines, total, shop.map(OrderableShop::minOrderValue).orElse(null), shop.map(OrderableShop::freeDeliveryThreshold).orElse(null),
                shop.map(OrderableShop::deliveryFee).orElse(0), CROWDED_FROM, problems);
    }
}
