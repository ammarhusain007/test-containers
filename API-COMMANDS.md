# API Test Commands Reference

## Create Order
```bash
curl -X POST http://localhost:8080/orders \
  -H "Content-Type: application/json" \
  -d '{
    "customerId": "CUST001",
    "productId": "PROD001",
    "quantity": 5,
    "totalAmount": 199.99
  }'
```

## Get Order by ID
```bash
curl http://localhost:8080/orders/{ORDER_ID}
```

## Get All Orders
```bash
curl http://localhost:8080/orders
```

## Update Order State
```bash
# To PAID
curl -X PUT http://localhost:8080/orders/{ORDER_ID}/state \
  -H "Content-Type: application/json" \
  -d '{"state": "PAID"}'

# To CONFIRMED
curl -X PUT http://localhost:8080/orders/{ORDER_ID}/state \
  -H "Content-Type: application/json" \
  -d '{"state": "CONFIRMED"}'

# To SHIPPED
curl -X PUT http://localhost:8080/orders/{ORDER_ID}/state \
  -H "Content-Type: application/json" \
  -d '{"state": "SHIPPED"}'

# To CLOSED
curl -X PUT http://localhost:8080/orders/{ORDER_ID}/state \
  -H "Content-Type: application/json" \
  -d '{"state": "CLOSED"}'
```

## Cancel Order
```bash
curl -X POST http://localhost:8080/orders/{ORDER_ID}/cancel
```

## Search Orders

### Search All
```bash
curl http://localhost:8080/orders/search
```

### Search by State
```bash
curl "http://localhost:8080/orders/search?state=PAID"
curl "http://localhost:8080/orders/search?state=CLOSED"
curl "http://localhost:8080/orders/search?state=CANCELLED"
```

### Search by Customer ID
```bash
curl "http://localhost:8080/orders/search?customerId=CUST001"
```
