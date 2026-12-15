package com.yimu.aps.order;

import com.yimu.aps.order.OrderDtos.OperationView;
import com.yimu.aps.order.OrderDtos.SummaryRow;
import com.yimu.aps.order.OrderPersistence.NewOrderOperation;
import com.yimu.aps.order.OrderPersistence.NewSalesOrder;
import com.yimu.aps.order.OrderPersistence.OrderOperation;
import com.yimu.aps.order.OrderPersistence.SalesOrder;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.time.LocalDateTime;
import java.util.List;

@Mapper
public interface OrderMapper {
    List<SummaryRow> selectPage(
            @Param("query") OrderQuery query,
            @Param("offset") int offset,
            @Param("limit") int limit
    );

    long count(@Param("query") OrderQuery query);

    SalesOrder selectById(@Param("id") long id);

    SalesOrder selectByProductionNo(@Param("productionNo") String productionNo);

    SummaryRow selectSummaryById(@Param("id") long id);

    int insert(@Param("order") NewSalesOrder order);

    int insertOperation(@Param("operation") NewOrderOperation operation);

    List<OrderOperation> selectOperations(@Param("orderId") long orderId);

    List<OperationView> selectOperationViews(@Param("orderId") long orderId);

    int maxCompletedQty(@Param("orderId") long orderId);

    int updateDelivery(
            @Param("id") long id,
            @Param("qty") int qty,
            @Param("dueAt") LocalDateTime dueAt,
            @Param("version") int version
    );

    int updateOperationPlannedQty(
            @Param("orderId") long orderId,
            @Param("qty") int qty
    );
}
