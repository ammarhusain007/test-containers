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
        logger.info("Searching for orders with state: {}", state.name());

        // Try keyword field first (exact match), then fallback to match query
        Query query = Query.of(q -> q
                .bool(b -> b
                        .should(s -> s
                                .term(t -> t
                                        .field("state.keyword")  // Use keyword subfield for exact match
                                        .value(state.name())
                                )
                        )
                        .should(s -> s
                                .match(m -> m
                                        .field("state")  // Fallback to analyzed field
                                        .query(state.name())
                                )
                        )
                        .minimumShouldMatch("1")
                )
        );

        logger.debug("Built query for state search: {}", query.toString());
        List<Order> results = executeSearch(query);
        logger.info("Search by state '{}' returned {} results", state.name(), results.size());
        return results;
    }

    public List<Order> searchByCustomerId(String customerId) throws IOException {
        Query query = Query.of(q -> q
                .bool(b -> b
                        .should(s -> s
                                .term(t -> t
                                        .field("customerId.keyword")  // Use keyword subfield
                                        .value(customerId)
                                )
                        )
                        .should(s -> s
                                .term(t -> t
                                        .field("customerId")  // Fallback to original field
                                        .value(customerId)
                                )
                        )
                        .minimumShouldMatch("1")
                )
        );

        List<Order> results = executeSearch(query);
        logger.info("Search by customerId '{}' returned {} results", customerId, results.size());
        return results;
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

        logger.debug("Executing search on index: {}", INDEX_NAME);
        SearchResponse<Map> response = client.search(request, Map.class);

        long totalHits = response.hits().total().value();
        logger.info("Elasticsearch returned {} total hits", totalHits);

        List<Order> orders = new ArrayList<>();

        for (Hit<Map> hit : response.hits().hits()) {
            logger.debug("Processing hit with id: {}, score: {}", hit.id(), hit.score());
            Map<String, Object> source = hit.source();
            if (source != null) {
                logger.debug("Hit source: {}", source);

                Order order = new Order();
                order.setId((String) source.get("id"));
                order.setCustomerId((String) source.get("customerId"));
                order.setProductId((String) source.get("productId"));
                order.setQuantity(((Number) source.get("quantity")).intValue());
                order.setTotalAmount(((Number) source.get("totalAmount")).doubleValue());

                String stateValue = (String) source.get("state");
                logger.debug("State value from Elasticsearch: '{}'", stateValue);
                order.setState(OrderState.valueOf(stateValue));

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
                logger.debug("Successfully added order {} to results", order.getId());
            } else {
                logger.warn("Hit with id {} has null source", hit.id());
            }
        }

        logger.info("Search returned {} orders after processing", orders.size());
        return orders;
    }
}

