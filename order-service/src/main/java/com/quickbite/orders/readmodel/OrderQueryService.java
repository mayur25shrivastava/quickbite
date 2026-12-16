package com.quickbite.orders.readmodel;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.quickbite.common.web.ApiException;
import com.quickbite.orders.api.dto.OrderItemResponse;
import com.quickbite.orders.api.dto.OrderViewResponse;
import com.quickbite.orders.api.dto.PageResponse;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

/** Query side of the orders: reads only the read model, never the write tables. */
@Service
public class OrderQueryService {

    private static final TypeReference<List<OrderItemResponse>> ITEMS_TYPE = new TypeReference<>() {
    };
    private static final TypeReference<List<OrderViewResponse.TimelineEntry>> TIMELINE_TYPE = new TypeReference<>() {
    };

    private final OrderViewStore views;
    private final ObjectMapper mapper;

    public OrderQueryService(OrderViewStore views, ObjectMapper mapper) {
        this.views = views;
        this.mapper = mapper;
    }

    /**
     * One order. The owner and admins may read it; for anybody else it looks like it does not exist (404), so order
     * ids cannot be probed. Also 404 for an order that was just created and is not projected yet: the read model
     * is eventually consistent (clients use the response of the POST, or retry shortly).
     */
    public OrderViewResponse getOrder(UUID orderId, UUID userId, boolean admin) {
        OrderViewRow row = views.findById(orderId)
                .filter(r -> admin || r.customerId().equals(userId))
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "Order not found"));
        return toResponse(row);
    }

    /** The caller's own orders, newest first. */
    public PageResponse<OrderViewResponse> listMine(UUID customerId, int page, int size) {
        List<OrderViewResponse> content = views.findByCustomer(customerId, size, page * size).stream()
                .map(this::toResponse)
                .toList();
        return PageResponse.of(content, page, size, views.countByCustomer(customerId));
    }

    private OrderViewResponse toResponse(OrderViewRow row) {
        try {
            return new OrderViewResponse(
                    row.orderId(), row.status(), row.restaurantId(), row.restaurantName(),
                    mapper.readValue(row.itemsJson(), ITEMS_TYPE), row.totalAmount(), row.currency(),
                    row.deliveryAddress(), mapper.readValue(row.timelineJson(), TIMELINE_TYPE),
                    row.eta(), row.createdAt(), row.updatedAt());
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Read model row " + row.orderId() + " is unreadable", e);
        }
    }
}
