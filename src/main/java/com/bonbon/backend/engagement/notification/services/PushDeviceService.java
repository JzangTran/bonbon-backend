package com.bonbon.backend.engagement.notification.services;

import java.util.Optional;
import com.bonbon.backend.identity.authentication.services.AccountLinks;

import java.util.List;
import java.util.UUID;

import com.bonbon.backend.shared.exception.BusinessException;

import com.bonbon.backend.engagement.notification.entity.PushDevice;
import com.bonbon.backend.engagement.notification.repository.PushDeviceRepository;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Which phones may be pushed to, per user (push-notifications.md "Lifecycle"). */
@Service
public class PushDeviceService {

    private final PushDeviceRepository devices;
    private final AccountLinks accounts;

    PushDeviceService(PushDeviceRepository devices, AccountLinks accounts) {
        this.devices = devices;
        this.accounts = accounts;
    }

    /**
     * Registers or refreshes a device. A token stays with the current user and the account linked to it (the customer and the
     * seller account of one person both push to the phone they switch on); any other account loses it, so a shared phone never
     * keeps pushing the previous person's orders.
     */
    @Transactional
    public void register(UUID userId, String token, String platform, String appVersion) {
        Optional<UUID> linked = accounts.linkedAccount(userId);
        List<PushDevice> existing = devices.findByKindAndToken("EXPO", token);
        existing.stream().filter(d -> !d.getUserId().equals(userId) && !linked.filter(d.getUserId()::equals).isPresent()
                && d.getStatus() == PushDevice.Status.ACTIVE).forEach(d -> d.mark(PushDevice.Status.REVOKED));
        Optional<PushDevice> mine = existing.stream().filter(d -> d.getUserId().equals(userId)).findFirst();
        if (mine.isPresent()) {
            mine.get().claim(userId, platform, appVersion);
            return;
        }
        try {
            devices.saveAndFlush(new PushDevice(userId, token, platform, appVersion));
        } catch (DataIntegrityViolationException e) {
            // Two registrations of the same token raced; the other one won.
        }
    }

    /** Logout: the device stops receiving this user's pushes. Another user's token is left alone. */
    @Transactional
    public void revoke(UUID userId, String token) {
        devices.findByKindAndToken("EXPO", token).stream().filter(d -> d.getUserId().equals(userId)).forEach(d -> d.mark(PushDevice.Status.REVOKED));
    }

    /** The phones this account is pushed to, newest first. */
    @Transactional(readOnly = true)
    public List<PushDevice> activeOf(UUID userId) {
        return devices.findActiveByUser(userId).stream().sorted(java.util.Comparator.comparing(PushDevice::getLastSeenAt).reversed()).toList();
    }

    /** "Remove" on the devices list, for example after losing a phone. Somebody else's device is simply not found. */
    @Transactional
    public void revokeById(UUID userId, UUID deviceId) {
        PushDevice device = devices.findById(deviceId).filter(d -> d.getUserId().equals(userId) && d.getStatus() == PushDevice.Status.ACTIVE)
                .orElseThrow(() -> BusinessException.notFound("DEVICE_NOT_FOUND", "Không tìm thấy thiết bị."));
        device.mark(PushDevice.Status.REVOKED);
    }
}
