package com.bhagwat.scm.order.controller;

import com.bhagwat.scm.order.entity.CommunityOrderHeader;
import com.bhagwat.scm.order.repository.CommunityOrderHeaderRepository;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class CommunityOrderRefControllerTest {
    @Test
    void returnsTheCommunityAndTheCycleOfAnOrderAndNothingAboutCustomers() {
        CommunityOrderHeaderRepository repo = mock(CommunityOrderHeaderRepository.class);
        CommunityOrderHeader h = new CommunityOrderHeader();
        h.setId(104L); h.setCommunityId("4845"); h.setCartCheckoutDate(LocalDate.of(2026, 12, 3));
        when(repo.findById(104L)).thenReturn(Optional.of(h));
        var r = new CommunityOrderRefController(repo).ref(104L);
        assertEquals(200, r.getStatusCode().value());
        Map<String, Object> b = r.getBody();
        assertEquals("4845", b.get("communityId"));
        assertEquals("2026-12-03", b.get("cycleDate"));
        assertNull(b.get("cartType"));
        assertEquals(java.util.Set.of("communityOrderId", "communityId", "cartType", "cycleDate", "deliveryDate"), b.keySet());
    }

    @Test
    void unknownOrderIsNotFound() {
        CommunityOrderHeaderRepository repo = mock(CommunityOrderHeaderRepository.class);
        when(repo.findById(1L)).thenReturn(Optional.empty());
        assertEquals(404, new CommunityOrderRefController(repo).ref(1L).getStatusCode().value());
    }
}
