package com.bonbon.backend.identity.account.services;

import com.bonbon.backend.identity.account.services.*;
import java.text.Normalizer;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import com.bonbon.backend.identity.account.services.AddressService;
import com.bonbon.backend.identity.account.dto.AddressDtos;
import com.bonbon.backend.identity.account.entity.Address;
import com.bonbon.backend.identity.account.repository.AddressRepository;
import com.bonbon.backend.shared.exception.BusinessException;
import com.bonbon.backend.shared.geo.Geocoder;
import com.bonbon.backend.shared.geo.PlaceDetail;


import java.util.Optional;
import java.util.UUID;

/** What other modules may read about a customer's saved delivery addresses. */
public interface AddressService {

    /** The caller's own address as it is right now, ready to be copied into an order; empty when it is not theirs. */
    Optional<Snapshot> snapshotFor(UUID customerId, UUID addressId);

    /** {@code address} is the detail line (building, floor, flat) followed by the geocoded address. */
    record Snapshot(String recipientName, String recipientPhone, String address, double lat, double lng) {
    }

    List<AddressDtos.View> list(UUID customerId);

    AddressDtos.View create(UUID customerId, AddressDtos.Create req);

    AddressDtos.View update(UUID customerId, UUID id, AddressDtos.Update req);

    AddressDtos.View makeDefault(UUID customerId, UUID id);

    void delete(UUID customerId, UUID id);
}
