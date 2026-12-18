package com.machining.aps.quality;

import com.machining.aps.auth.AppUserDetails;
import com.machining.aps.auth.CurrentUser;
import com.machining.aps.auth.RbacService;
import com.machining.aps.common.ApiException;
import org.springframework.stereotype.Component;

import java.util.Collection;
import java.util.HashSet;
import java.util.Set;

@Component
public class QualityOrderAccess {
    private final QualityMapper mapper;
    private final RbacService rbacService;

    public QualityOrderAccess(QualityMapper mapper, RbacService rbacService) {
        this.mapper = mapper;
        this.rbacService = rbacService;
    }

    public AppUserDetails requireUser() {
        return CurrentUser.details()
                .orElseThrow(() -> ApiException.unauthorized("UNAUTHORIZED", "请先登录"));
    }

    public OrderScope requireOrder(long orderId) {
        OrderScope order = mapper.findOrderScope(orderId);
        if (order == null) {
            throw ApiException.notFound("订单不存在");
        }
        return order;
    }

    public OrderScope requireOrderByProductionNo(String productionNo) {
        OrderScope order = mapper.findOrderScopeByProductionNo(productionNo);
        if (order == null) {
            throw ApiException.notFound("生产编号对应的订单不存在");
        }
        return order;
    }

    public OrderScope resolveOrder(Long orderId, String productionNo) {
        String normalizedProductionNo = trimToNull(productionNo);
        OrderScope order;
        if (orderId != null) {
            order = requireOrder(orderId);
            if (normalizedProductionNo != null
                    && !order.productionNo().equals(normalizedProductionNo)) {
                throw ApiException.badRequest("生产编号与订单 ID 不匹配");
            }
        } else {
            if (normalizedProductionNo == null) {
                throw ApiException.badRequest("请选择订单或填写生产编号");
            }
            order = requireOrderByProductionNo(normalizedProductionNo);
        }
        return order;
    }

    public OrderScope requireAccessibleOrder(long orderId) {
        OrderScope order = requireOrder(orderId);
        assertCanAccess(order);
        return order;
    }

    public OrderScope resolveAccessibleOrder(Long orderId, String productionNo) {
        OrderScope order = resolveOrder(orderId, productionNo);
        assertCanAccess(order);
        return order;
    }

    public void assertCanAccess(OrderScope order) {
        AppUserDetails user = requireUser();
        if (!"ALL".equals(user.dataScope())
                && !rbacService.canAccessLine(user, order.lineCode())) {
            throw ApiException.forbidden("ORDER_LINE_SCOPE_DENIED",
                    "当前账号无权访问该产线的订单追溯信息");
        }
    }

    /** Filters collection results without turning a foreign order into an existence oracle. */
    public Set<Long> accessibleOrderIds(Collection<Long> orderIds) {
        AppUserDetails user = requireUser();
        if ("ALL".equals(user.dataScope())) {
            return new HashSet<>(orderIds);
        }
        Set<Long> allowed = new HashSet<>();
        for (Long orderId : orderIds) {
            if (orderId == null) {
                continue;
            }
            OrderScope order = requireOrder(orderId);
            if (rbacService.canAccessLine(user, order.lineCode())) {
                allowed.add(orderId);
            }
        }
        return allowed;
    }

    public static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    public record OrderScope(long id, String productionNo, String lineCode) {
    }
}
