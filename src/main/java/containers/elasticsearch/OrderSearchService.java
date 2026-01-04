package containers.elasticsearch;

import co.elastic.clients.elasticsearch.ElasticsearchClient;
import co.elastic.clients.elasticsearch._types.query_dsl.Query;
import co.elastic.clients.elasticsearch.core.IndexRequest;
import co.elastic.clients.elasticsearch.core.SearchRequest;
import co.elastic.clients.elasticsearch.core.SearchResponse;
import co.elastic.clients.elasticsearch.core.search.Hit;
import containers.model.Order;
import containers.model.OrderState;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public class OrderSearchService {
    private static final Logger logger = LoggerFactory.getLogger(OrderSearchService.class);
    private static final String INDEX_NAME = "orders";
    private static final DateTimeFormatter ES_DATE_FORMATTER = DateTimeFormatter.ISO_LOCAL_DATE_TIME;
    private final ElasticsearchClient client;

    public OrderSearchService(ElasticsearchClient client) {
        this.client = client;
    }

    public void indexOrder(Order order) throws IOException {
        Map<String, Object> document = new HashMap<>();
        document.put("id", order.getId());
        document.put("customerId", order.getCustomerId());
        document.put("productId", order.getProductId());
        document.put("quantity", order.getQuantity());
        document.put("totalAmount", order.getTotalAmount());
        document.put("state", order.getState().name());

        // Format dates properly for Elasticsearch
        if (order.getCreatedAt() != null) {
            document.put("createdAt", order.getCreatedAt().format(ES_DATE_FORMATTER));
        }
        if (order.getUpdatedAt() != null) {
            document.put("updatedAt", order.getUpdatedAt().format(ES_DATE_FORMATTER));
        }

        IndexRequest<Map<String, Object>> request = IndexRequest.of(i -> i
                .index(INDEX_NAME)
                .id(order.getId())
                .document(document)
        );

        client.index(request);
        logger.info("Order indexed in Elasticsearch: {} with dates createdAt={}, updatedAt={}",
                    order.getId(),
                    order.getCreatedAt() != null ? order.getCreatedAt().format(ES_DATE_FORMATTER) : "null",
                    order.getUpdatedAt() != null ? order.getUpdatedAt().format(ES_DATE_FORMATTER) : "null");
    }

    public List<Order> searchByState(OrderState state) throws IOException {
        Query query = Query.of(q -> q
                .term(t -> t
                        .field("state")
                        .value(state.name())
                )
        );

        return executeSearch(query);
    }

    public List<Order> searchByCustomerId(String customerId) throws IOException {
        Query query = Query.of(q -> q
                .term(t -> t
                        .field("customerId")
                        .value(customerId)
                )
        );

        return executeSearch(query);
    }

    public List<Order> searchAll() throws IOException {
        Query query = Query.of(q -> q.matchAll(m -> m));
        return executeSearch(query);
    }

    private List<Order> executeSearch(Query query) throws IOException {
        SearchRequest request = SearchRequest.of(s -> s
                .index(INDEX_NAME)
                .query(query)
                .size(100)
        );

        SearchResponse<Map> response = client.search(request, Map.class);
        List<Order> orders = new ArrayList<>();

        for (Hit<Map> hit : response.hits().hits()) {
            Map<String, Object> source = hit.source();
            if (source != null) {
                Order order = new Order();
                order.setId((String) source.get("id"));
                order.setCustomerId((String) source.get("customerId"));
                order.setProductId((String) source.get("productId"));
                order.setQuantity(((Number) source.get("quantity")).intValue());
                order.setTotalAmount(((Number) source.get("totalAmount")).doubleValue());
                order.setState(OrderState.valueOf((String) source.get("state")));

                // Parse dates using the same formatter
                String createdAtStr = (String) source.get("createdAt");
                if (createdAtStr != null) {
                    order.setCreatedAt(LocalDateTime.parse(createdAtStr, ES_DATE_FORMATTER));
                }

                String updatedAtStr = (String) source.get("updatedAt");
                if (updatedAtStr != null) {
                    order.setUpdatedAt(LocalDateTime.parse(updatedAtStr, ES_DATE_FORMATTER));
                }

                orders.add(order);
            }
        }

        logger.info("Search returned {} orders", orders.size());
        return orders;
    }
}

