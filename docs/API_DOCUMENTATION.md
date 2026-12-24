# Documentación REST API — TitaniumBOE-Sim

**Puerto:** `9091`  
**Base URL:** `http://localhost:9091`  
**Autenticación:** HTTP Basic Auth  
**Formato:** JSON (UTF-8)

---

## Acceso a Documentación Interactiva

Una vez que el servidor esté corriendo:

| Interfaz | URL | Descripción |
|----------|-----|-------------|
| **Scalar UI** | http://localhost:9091/api/docs | Recomendada — UI moderna con ejemplos de código |
| **Swagger UI** | http://localhost:9091/api/swagger | Alternativa clásica |
| **OpenAPI JSON** | http://localhost:9091/openapi | Especificación cruda |

---

## Iniciar el Servidor

```bash
# Build y arranque rápido (modo demo — usuarios y datos precargados)
mvn clean package -DskipTests
DEMO_MODE=true java -jar target/boe-simulator-*.jar
```

**Credenciales demo:**
- `TRD1` / `Pass1234`
- `TRD2` / `Pass5678`

---

## Autenticación

Todos los endpoints marcados con **🔐** requieren credenciales via HTTP Basic Auth:

```bash
# Header manual
curl -H "Authorization: Basic $(echo -n 'TRD1:Pass1234' | base64)" \
     http://localhost:9091/api/orders/active

# Forma abreviada con curl
curl -u TRD1:Pass1234 http://localhost:9091/api/orders/active
```

---

## Endpoints

### Sistema

#### `GET /api/health`

Estado del servidor. No requiere autenticación.

```bash
curl http://localhost:9091/api/health
```

```json
{
  "status": "UP",
  "uptime": "00:03:42",
  "activeConnections": 2,
  "totalOrders": 847,
  "totalTrades": 312
}
```

---

### Autenticación

#### `POST /api/auth/register`

Registra un nuevo usuario.

```bash
curl -X POST http://localhost:9091/api/auth/register \
  -H "Content-Type: application/json" \
  -d '{"username": "TRD3", "password": "MiPass123!"}'
```

```json
{ "success": true, "message": "Usuario registrado correctamente" }
```

| Código | Significado |
|--------|-------------|
| 201 | Usuario creado |
| 409 | Username ya existe |
| 400 | Datos inválidos |

#### `POST /api/auth/login` 🔐

Valida credenciales (retorna 200 si son correctas, 401 si no).

```bash
curl -u TRD1:Pass1234 -X POST http://localhost:9091/api/auth/login
```

---

### Símbolos y Market Data

#### `GET /api/symbols`

Lista todos los símbolos con actividad en el simulador.

```bash
curl http://localhost:9091/api/symbols
```

```json
["AAPL", "MSFT", "SPX", "SPXW", "TSLA"]
```

#### `GET /api/symbols/{symbol}`

Market data de un símbolo: best bid/ask, último precio, volumen.

```bash
curl http://localhost:9091/api/symbols/AAPL
```

```json
{
  "symbol": "AAPL",
  "bestBid": 149.75,
  "bestAsk": 150.25,
  "lastTradePrice": 150.00,
  "volume": 2400
}
```

---

### Órdenes

#### `POST /api/orders` 🔐

Envía una nueva orden. El servidor la procesa a través del matching engine y retorna el estado inicial.

```bash
curl -X POST http://localhost:9091/api/orders \
  -u TRD1:Pass1234 \
  -H "Content-Type: application/json" \
  -d '{
    "symbol": "AAPL",
    "side": "BUY",
    "orderQty": 100,
    "price": 150.50,
    "orderType": "LIMIT",
    "capacity": "CUSTOMER"
  }'
```

**Body — campos:**

| Campo | Tipo | Requerido | Valores |
|-------|------|-----------|---------|
| `symbol` | string | Sí | Símbolo del activo |
| `side` | string | Sí | `BUY`, `SELL` |
| `orderQty` | int | Sí | 1 – 999,999 |
| `price` | decimal | Para LIMIT | Precio límite |
| `orderType` | string | Sí | `LIMIT`, `MARKET` |
| `capacity` | string | Sí | `CUSTOMER`, `AGENCY`, `MARKET_MAKER`, `PRINCIPAL` |
| `account` | string | No | Cuenta del cliente |

**Respuesta:**

```json
{
  "success": true,
  "data": {
    "clOrdID": "ORD-1714500000001",
    "symbol": "AAPL",
    "side": "BUY",
    "orderQty": 100,
    "leavesQty": 100,
    "price": 150.50,
    "orderType": "LIMIT",
    "status": "LIVE",
    "createdAt": 1714500000001
  }
}
```

#### `GET /api/orders/active` 🔐

Órdenes vivas (LIVE, PARTIALLY_FILLED) del usuario autenticado.

```bash
curl -u TRD1:Pass1234 http://localhost:9091/api/orders/active
```

#### `GET /api/orders/{clOrdID}` 🔐

Detalle de una orden por su ID de cliente.

```bash
curl -u TRD1:Pass1234 http://localhost:9091/api/orders/ORD-1714500000001
```

#### `DELETE /api/orders/{clOrdID}` 🔐

Cancela una orden viva. Retorna `404` si no existe o no pertenece al usuario autenticado.

```bash
curl -X DELETE -u TRD1:Pass1234 \
     http://localhost:9091/api/orders/ORD-1714500000001
```

```json
{ "success": true, "message": "Orden cancelada" }
```

---

### Posiciones

#### `GET /api/positions` 🔐

Todas las posiciones del usuario (netas por símbolo tras fills).

```bash
curl -u TRD1:Pass1234 http://localhost:9091/api/positions
```

```json
[
  { "symbol": "AAPL", "quantity": 200, "avgPrice": 150.25, "unrealizedPnL": 50.00 },
  { "symbol": "MSFT", "quantity": -100, "avgPrice": 310.00, "unrealizedPnL": -30.00 }
]
```

#### `GET /api/positions/{symbol}` 🔐

Posición neta en un símbolo específico.

```bash
curl -u TRD1:Pass1234 http://localhost:9091/api/positions/AAPL
```

---

### Trades

#### `GET /api/trades/my` 🔐

Trades del usuario autenticado (como comprador o vendedor), incluidos los cancelados y corregidos.

```bash
curl -u TRD1:Pass1234 http://localhost:9091/api/trades/my
```

```json
{
  "success": true,
  "data": [
    {
      "tradeId": 1000042,
      "symbol": "AAPL",
      "quantity": 100,
      "price": 150.25,
      "notionalValue": 15025.00,
      "executionTime": 1797025452.057348043,
      "buyOrderId": 1000040,
      "sellOrderId": 1000041,
      "status": "EXECUTED"
    }
  ]
}
```

`executionTime` va en segundos epoch con nanosegundos. `status` es `EXECUTED`, `CORRECTED` (precio y tamaño ya son los corregidos) o `BUSTED` (precio y tamaño son los últimos antes del bust).

#### `GET /api/trades/recent` 🔐

Últimos trades del mercado (todos los usuarios).

```bash
curl -u TRD1:Pass1234 http://localhost:9091/api/trades/recent
```

#### `GET /api/trades/symbol/{symbol}` 🔐

Trades de un símbolo específico (mercado completo).

```bash
curl -u TRD1:Pass1234 http://localhost:9091/api/trades/symbol/AAPL
```

#### `POST /api/trades/{tradeId}/bust` 🔐 Trade Desk

Cancela (bust) un trade. Solo lo puede usar el usuario de `BOE_TRADE_DESK_USER`; sin esa variable, el Trade Desk está cerrado y responde 403.
Cada lado con sesión BOE recibe un Trade Cancel or Correct (BOEv3 `0x09D4`, BOEv2 `0x2D`) con `CorrectedPrice` y `CorrectedSize` en 0.
Las órdenes no se reabren y conservan sus fills; las posiciones dejan de contar el trade.

```bash
curl -u DESK:Pass1234 -X POST http://localhost:9091/api/trades/1000042/bust
```

#### `POST /api/trades/{tradeId}/correct` 🔐 Trade Desk

Corrige el precio, el tamaño o ambos. Un campo omitido conserva su valor; el tamaño va de 1 al tamaño actual. Un trade corregido se puede volver a corregir o cancelar.

```bash
curl -u DESK:Pass1234 -X POST http://localhost:9091/api/trades/1000042/correct \
  -H "Content-Type: application/json" -d '{"price": 150.20, "size": 80}'
```

| Código | Caso |
|--------|------|
| 400 | Precio no positivo, tamaño fuera de 1..actual, o nada que corregir |
| 403 | No es el usuario del Trade Desk, o el Trade Desk está cerrado |
| 404 | El trade no existe |
| 409 | El trade ya está cancelado |

---

### Simulador (Admin)

Todas las rutas `/api/simulator/*` requieren Basic Auth, como órdenes, posiciones y trades.

#### `GET /api/simulator/status`

Estado general del simulador: uptime, órdenes totales, matches.

```bash
curl -u TRD1:Pass1234 http://localhost:9091/api/simulator/status
```

#### `GET /api/simulator/bots`

Lista de bots configurados y su estado.

```bash
curl -u TRD1:Pass1234 http://localhost:9091/api/simulator/bots
```

```json
[
  { "id": "market-maker", "status": "RUNNING", "ordersPlaced": 1240, "fills": 87 },
  { "id": "trend-follower", "status": "RUNNING", "ordersPlaced": 430, "fills": 23 },
  { "id": "random-trader", "status": "STOPPED", "ordersPlaced": 0, "fills": 0 }
]
```

#### `POST /api/simulator/bots/{botId}/start`

#### `POST /api/simulator/bots/{botId}/stop`

```bash
curl -X POST -u TRD1:Pass1234 http://localhost:9091/api/simulator/bots/TRADER-001/start
curl -X POST -u TRD1:Pass1234 http://localhost:9091/api/simulator/bots/MM-001/stop
```

---

## WebSocket Feed

**Endpoint:** `ws://localhost:9091/ws/feed`

Los datos de mercado (trades y libro) son públicos: basta con suscribirse a un símbolo. El estado de las
órdenes es privado: solo lo recibe su dueño, después de iniciar sesión en la conexión.

```javascript
const ws = new WebSocket('ws://localhost:9091/ws/feed');

ws.onopen = () => {
  ws.send(JSON.stringify({ action: 'subscribe', symbol: 'AAPL' }));
  ws.send(JSON.stringify({ action: 'login', username: 'TRD1', password: 'Pass1234' })); // solo para order_status
};

ws.onmessage = (event) => {
  const msg = JSON.parse(event.data);
  switch (msg.type) {
    case 'trade':
      console.log(`Trade: ${msg.symbol} ${msg.quantity} @ ${msg.price}`);
      break;
    case 'orderbook':
      console.log(`Book update: ${msg.symbol}`, msg.bids, msg.asks);
      break;
    case 'order_status':
      console.log(`Order ${msg.clOrdID} → ${msg.state}`);
      break;
  }
};
```

**Acciones del cliente:**

| `action` | Campos | Respuesta |
|------|--------|-------------|
| `subscribe` / `unsubscribe` | symbol | `subscribed` / `unsubscribed` |
| `login` | username, password | `logged_in`; con credenciales incorrectas, `error` y cierre con código 1008 |
| `ping` | — | `pong` |

**Tipos de eventos:**

| `type` | Campos | Quién lo recibe |
|------|--------|-------------|
| `trade` | tradeId, symbol, price, quantity, notionalValue, executionTime | Suscritos al símbolo |
| `orderbook` | symbol, bids[], asks[], lastTradePrice | Suscritos al símbolo |
| `order_status` | clOrdID, orderID, symbol, side, orderQty, leavesQty, cumQty, price, state, lastModified | Solo el dueño de la orden, con sesión iniciada |

---

## Códigos de Respuesta

| Código | Significado |
|--------|-------------|
| 200 | OK |
| 201 | Recurso creado |
| 400 | Request inválido (campos faltantes o malformados) |
| 401 | No autenticado (credenciales requeridas) |
| 403 | No autorizado (la orden no pertenece al usuario, o no es el usuario del Trade Desk) |
| 404 | Recurso no encontrado |
| 409 | Conflicto (username duplicado, ClOrdID duplicado, trade ya cancelado) |
| 500 | Error interno del servidor |

---

## Formato de Error

```json
{
  "success": false,
  "error": "Order not found: ORD-9999999",
  "timestamp": 1714500005000
}
```

---

## Variables de Entorno

| Variable | Default | Descripción |
|----------|---------|-------------|
| `DEMO_MODE` | `true` | Pre-carga usuarios demo y datos de mercado |
| `BOE3_UNITIZED_PORT` | `8082` | Puerto BOEv3 unitizado (TCP); `0` lo apaga |
| `BOE3_CONVENIENCE_PORT` | `8083` | Puerto BOEv3 de conveniencia (TCP); `0` lo apaga |
| `BOE3_SECONDARY_PORT` | `8084` | Puerto BOEv3 secundario inactivo (TCP): solo deep replay; `0` lo apaga |
| `BOE_PORT` | `8081` | Puerto BOEv2, congelado (TCP) |
| `BOE_DEFAULT_EFID` | ninguno | EFID por defecto del puerto (1 a 4 letras): completa un ClearingFirm en blanco en New Order y, en BOEv3, en Cancel y Modify |
| `BOE_TRADE_DESK_USER` | ninguno | Único usuario que puede cancelar o corregir trades; sin ella, el Trade Desk está cerrado |
| `API_PORT` | `9091` | Puerto REST API |
| `LOG_LEVEL` | `INFO` | Verbosidad de logs (`FINE`, `INFO`, `WARNING`) |
| `ADMIN_USERNAME` | — | Usuario admin en modo no-demo |
| `ADMIN_PASSWORD` | — | Contraseña admin |

---

## Referencia del Protocolo BOE Nativo

Para interactuar directamente por TCP con el protocolo BOE binario:

- BOEv3 (puertos `8082`, `8083` y `8084`): [`docs/ARCHITECTURE.md`](ARCHITECTURE.md), sección 5.5, y la [spec v1.1.30](https://cdn.cboe.com/resources/techspec/technical-specifications-cboe-titanium-u-s-options-boev3-specification.pdf)
- BOEv2 (puerto `8081`): [`docs/BOE Protocol Specification - Quick Reference.md`](BOE%20Protocol%20Specification%20-%20Quick%20Reference.md)
