# Arquitectura Técnica — TitaniumBOE-Sim

**Versión del documento:** 3.0  
**Protocolos de referencia:** Cboe Titanium U.S. Options BOEv3 Specification v1.1.30 (principal) y BOE Specification v2.11.90 (BOEv2, congelado)  
**Runtime:** Java 21 · Maven 3.9 · Virtual Threads

---

## 1. Contexto del Problema

El protocolo **Binary Order Entry (BOE)** de Cboe es un protocolo binario de baja latencia usado para enviar órdenes de opciones en exchanges institucionales. Su complejidad radica en:

- **Formato binario Little Endian** — cada campo tiene un offset fijo, tamaño exacto y tipo propio (`Binary`, `Alpha`, `Text`, `Binary Price` con 4 decimales implícitos, `DateTime` en nanosegundos).
- **Campos opcionales controlados por bitfields** — la presencia de cada campo se negocia por sesión mediante un *Return Bitfields Parameter Group* en el Login Request. Cada mensaje es auto-descriptivo.
- **Múltiples versiones del protocolo** — BOEv2 negocia campos con bitfields; BOEv3 usa layouts fijos con otro header (`B0 E3`, 12 bytes). Cboe mantuvo ambos durante la migración, y el simulador también: los dos dialectos comparten un solo motor (sección 5.5).
- **Flujo de sesión estricto** — Login obligatorio antes de cualquier orden; secuencias por matching unit; heartbeats en ambas direcciones.

TitaniumBOE-Sim resuelve esto en Java 21 con una implementación completa y testeable del protocolo, un motor de matching real, y una capa de persistencia y REST API, todo en un único JAR.

---

## 2. Visión General del Sistema

```
┌──────────────────────────────────────────────────────────────────────────┐
│                         Clientes Externos                                 │
│  Browser ─────────── REST / WebSocket ─────────── Cliente BOE (TCP)     │
└────────────┬─────────────────────────────────────────────────────┬───────┘
             │ HTTP/WS (puerto 9091)                               │ TCP: BOEv3 8082-8084, BOEv2 8081
             ▼                                                     ▼
┌────────────────────────────┐              ┌────────────────────────────────┐
│      RestApiServer         │              │       CboeServer               │
│  Javalin 7.3 + Scalar UI   │              │  ServerSocketChannel           │
│  ┌──────────┬───────────┐  │              │  VirtualThread por conexión     │
│  │ REST     │ WebSocket │  │              │  ┌──────────────────────────┐  │
│  │ endpoints│ /ws/feed  │  │              │  │ V3ConnectionHandler + v2 │  │
│  └──────────┴───────────┘  │              │  │  - Login / Logout / HB   │  │
└────────────┬───────────────┘              │  │  → OrderEntry (común)    │  │
             │                              │  └────────────┬─────────────┘  │
             │                              └───────────────┼────────────────┘
             │                                              │
             └──────────────────────┬───────────────────────┘
                                    │
                    ┌───────────────▼──────────────────┐
                    │           OrderManager            │
                    │  Valida, enruta, responde         │
                    └───────────────┬──────────────────┘
                                    │
               ┌────────────────────┼─────────────────────┐
               │                    │                       │
    ┌──────────▼───────┐  ┌─────────▼────────┐  ┌─────────▼──────────┐
    │  MatchingEngine   │  │  OrderRepository │  │  TradeRepository   │
    │  synchronized     │  │  (RocksDB async) │  │  (RocksDB async)   │
    │  por símbolo      │  └──────────────────┘  └────────────────────┘
    │  ┌────────────┐  │
    │  │ OrderBook  │  │  ── TreeMap<BigDecimal, List<Order>>
    │  │ (por sym.) │  │  ── precio-tiempo (FIFO por nivel)
    │  └────────────┘  │
    └──────────────────┘
               │
    ┌──────────▼──────────┐
    │   BotManager        │
    │  MarketMaker        │
    │  TrendFollower      │
    │  RandomTrader       │
    └─────────────────────┘
```

---

## 3. Stack Tecnológico

| Capa | Tecnología | Justificación |
|------|-----------|---------------|
| Runtime | Java 21, Virtual Threads | Un VThread por conexión TCP sin overhead de OS threads; 500 conexiones simultáneas probadas |
| Build | Maven 3.9, maven-shade-plugin | Un solo JAR ejecutable con todas las dependencias |
| Servidor BOE | NIO ServerSocketChannel | No bloqueante en el accept; cada cliente corre en su propio VThread |
| REST / WebSocket | Javalin 7.3 (Jetty 12.1) | Ligero, sin reflection en el hot path, compatible con VThreads. Todas las rutas se declaran dentro de `Javalin.create(config -> …)` |
| Persistencia | RocksDB 9.11 | Escritura asíncrona (write-behind queue), alta throughput para órdenes |
| Seguridad | JBCrypt | Hash de contraseñas con work factor configurable |
| Testing | JUnit 5 + Awaitility | 618 tests; pruebas de wire format contra la spec |

> Las dependencias están al día; el CVE-2026-6790 de Jetty 11 se cerró al pasar a Javalin 7.3 / Jetty 12.1 (ver `SECURITY.md`).

---

## 4. Capa de Protocolo BOE

### 4.1 Jerarquía de Mensajes (Java 21 Sealed Classes)

```
BoeProtocolMessage (sealed abstract)
├── SessionMessage (sealed abstract)
│   ├── LoginRequestMessage       (0x37) ← Member → Cboe
│   ├── LoginResponseMessage      (0x24) ← Cboe → Member
│   ├── LogoutRequestMessage      (0x02) ← Member → Cboe
│   ├── LogoutResponseMessage     (0x08) ← Cboe → Member
│   ├── ClientHeartbeatMessage    (0x03) ← Member → Cboe
│   ├── ServerHeartbeatMessage    (0x09) ← Cboe → Member
│   └── ReplayCompleteMessage     (0x13) ← Cboe → Member
│
└── ApplicationMessage (sealed abstract)
    ├── NewOrderMessage           (0x38) ← Member → Cboe
    ├── CancelOrderMessage        (0x39) ← Member → Cboe
    ├── ModifyOrderMessage        (0x3A) ← Member → Cboe
    ├── OrderAcknowledgmentMessage(0x25) ← Cboe → Member
    ├── OrderRejectedMessage      (0x26) ← Cboe → Member
    ├── OrderModifiedMessage      (0x27) ← Cboe → Member
    ├── UserModifyRejectedMessage (0x29) ← Cboe → Member
    ├── OrderCancelledMessage     (0x2A) ← Cboe → Member
    ├── CancelRejectedMessage     (0x2B) ← Cboe → Member
    ├── MassCancelAcknowledgmentMessage (0x36) ← Cboe → Member
    ├── OrderExecutedMessage      (0x2C) ← Cboe → Member
    └── OrderRestatedMessage      (0x28) ← Cboe → Member
```

Las sealed classes permiten **pattern matching exhaustivo** en el dispatcher:

```java
switch (message) {
    case NewOrderMessage m    -> handleNewOrder(m);
    case CancelOrderMessage m -> handleCancelOrder(m);
    case ModifyOrderMessage m -> handleModifyOrder(m);
    // El compilador verifica exhaustividad
}
```

### 4.2 Header de Mensajes (BOEv2: 10 bytes)

```
Offset  Len  Campo            Notas
------  ---  ---------------  -------------------------------------------------
0       2    StartOfMessage   Siempre 0xBA 0xBA
2       2    MessageLength    Bytes del mensaje incluyendo este campo, sin SOM
4       1    MessageType      Identificador 1 byte del tipo de mensaje
5       1    MatchingUnit     Siempre 0 en mensajes inbound
6       4    SequenceNumber   Contador LE 32-bit por stream de aplicación
```

**Fórmula:** `MessageLength = total_bytes - 2`  
**Endianness:** Little Endian en todos los campos binarios (Intel x86 byte order)

### 4.3 Tipos de Datos del Protocolo

| Tipo | Tamaño | Representación | Ejemplo |
|------|--------|----------------|---------|
| `Binary` | variable | LE unsigned | `64 00 00 00` = 100 |
| `Binary Price` | 8 bytes | LE signed, 4 decimales implícitos | `08 E2 01 00...` = 12.34 (= 123400 / 10000) |
| `Short Binary Price` | 4 bytes | LE signed, 4 decimales implícitos | `0C 30 00 00` = 1.23 |
| `DateTime` | 8 bytes | Nanosegundos desde Unix epoch (UTC) | `1294909373757324000` = 2011-01-13 09:02:53.757324 UTC |
| `Date` | 4 bytes | LE unsigned, YYYYMMDD como entero | `EF DB 32 01` = 20110319 |
| `Text` | variable | ASCII, relleno con NUL (0x00) | `"ABC\x00\x00"` |
| `Alpha` | variable | ASCII, relleno con NUL (0x00) | `"MSFT\x00\x00\x00\x00"` |

### 4.4 Campos Opcionales y Bitfields

Los mensajes como New Order y Modify Order incluyen campos opcionales controlados por bytes de bitfield:

```
[Fixed Header (10B)] [Campo fijo...] [NumBitfields (1B)] [Bitfield₁] ... [BitfieldN] [Campo_opt₁] [Campo_opt₂] ...
```

**Regla:** los campos opcionales aparecen en orden — primer bitfield primero, bit menos significativo primero dentro de cada byte.

**Negociación en login:** el cliente declara via el *Return Bitfields Parameter Group* (`0x81`) qué campos quiere recibir en cada tipo de mensaje de respuesta. El servidor respeta esa negociación durante toda la sesión y cada mensaje de respuesta es auto-descriptivo (incluye sus propios bitfield bytes).

Todos los mensajes de respuesta (Order Acknowledgment, Rejected, Modified, Restated, User Modify
Rejected, Cancelled, Cancel Rejected, Execution) usan el mismo codificador:

| Pieza | Papel |
|---|---|
| `ReturnField` | Catálogo de los 84 campos que la spec permite pedir: byte, bit, longitud y tipo (Tabla 133 y *List of Optional Fields*, p.196) |
| `ReturnBitfieldRules` | Qué bits permite cada mensaje (*Return Bitfields Per Message*, p.180) |
| `ReturnFields` | Valores de un mensaje; `select` cruza lo negociado con lo permitido y `writeTo` escribe NumberOfReturnBitfields, los bitfields y los campos en orden byte → bit |
| `OrderReturnFields` | Rellena los valores desde la orden (o desde el New Order rechazado) |

Reglas (p.111): se envía **exactamente** lo que el cliente pidió para ese tipo de mensaje; un campo
pedido sin dato va relleno de ceros; si no pidió nada, NumberOfReturnBitfields = 0. Los campos
informativos del New Order (EchoText, CMTANumber, ClearingOptionalData…) se guardan en bruto en la
orden y se devuelven tal cual.

### 4.5 Binary Price: Implementación

```java
public record BinaryPrice(long rawValue) {

    public static BinaryPrice fromPrice(BigDecimal price) {
        long raw = price.setScale(4, RoundingMode.HALF_UP)
                        .multiply(BigDecimal.valueOf(10000))
                        .longValueExact();
        return new BinaryPrice(raw);
    }

    public BigDecimal toPrice() {
        return BigDecimal.valueOf(rawValue).divide(BigDecimal.valueOf(10000), 4, RoundingMode.HALF_UP);
    }

    public void putInto(ByteBuffer buf) {   // sin asignación, para el hot path
        buf.putLong(rawValue);
    }
}
```

`12.3400` → rawValue `123400` → wire `08 E2 01 00 00 00 00 00`

**Cuatro decisiones en estas pocas líneas:**

- **Nunca `double` para dinero.** Un error de redondeo de un ULP puede hacer que dos órdenes
  crucen cuando no deben.
- **`long` como representación interna, no `BigDecimal`.** El protocolo transmite un entero con
  4 decimales implícitos: el `long` *es* el formato de cable. `BigDecimal` solo aparece en la
  frontera de la API.
- **`longValueExact()` y no `longValue()`.** Si el precio desborda un `long`, lanza
  `ArithmeticException` en lugar de truncar en silencio.
- **`putInto(ByteBuffer)`** escribe directamente sobre un buffer existente, sin asignar un
  array intermedio como hace `toBytes()`.

---

## 5. Capa del Servidor BOE

### 5.1 Modelo de Concurrencia

```
CboeServer
  └── ServerSocketChannel (non-blocking accept)
        └── Por cada conexión aceptada:
              Thread.ofVirtual().start(() -> {
                  ClientConnectionHandler handler = new ClientConnectionHandler(socket, ...);
                  handler.run();  // Bucle bloqueante — el VThread gestiona el bloqueo
              })
```

Java 21 Virtual Threads permiten el modelo de programación más simple (blocking I/O) sin el overhead de OS threads reales. Cada conexión tiene sus propios VThreads; probado con 500 conexiones simultáneas.

### 5.2 ClientConnectionHandler — Flujo de Sesión

```
                     ┌─ Conexión TCP establecida ─┐
                     │                            │
                     ▼                            │
              [Lee LoginRequest]                  │
                     │                            │
          ┌──────────▼────────────┐               │
          │  AuthenticationService│               │
          │  - Busca usuario BD   │               │
          │  - BCrypt.checkpw()   │               │
          └──────────┬────────────┘               │
                     │ OK / FAIL                  │
          ┌──────────▼────────────┐               │
          │  Envía LoginResponse  │               │
          │  Negocia ReturnBFlds  │               │
          └──────────┬────────────┘               │
                     │                            │
         ┌───────────▼─────────────┐              │
         │   Bucle de mensajes     │◄─────────────┘
         │   (HeartbeatMonitor)    │
         │  switch(message) {      │
         │    NewOrder    → ...    │
         │    CancelOrder → ...    │
         │    ModifyOrder → ...    │
         │    ClientHB    → ...    │
         │    LogoutReq   → ...    │
         │  }                      │
         └───────────┬─────────────┘
                     │
              [LogoutRequest / timeout]
              Envía Logout → cierra socket
```

### 5.3 Secuencias, Reconexión y Replay

El estado de secuencia pertenece a la **sesión BOE** (usuario + SessionSubID), no a la conexión
TCP: vive en `BoeSessionRegistry` y sobrevive a desconexiones. Se borra con el cierre del día o al
reiniciar el servidor (equivale a empezar un día nuevo).

| Tráfico | MatchingUnit | SequenceNumber | ¿Replay? |
|---|---|---|---|
| Mensajes de sesión (Login Response, Logout, Server Heartbeat, Replay Complete) | 0 | 0 | No |
| Aplicación sin secuencia (Order Rejected, User Modify Rejected, Cancel Rejected, Mass Cancel Acknowledgment) | 0 | 0 | No |
| Aplicación secuenciada (Ack, Modified, Cancelled, Execution…) | 1 | 1, 2, 3… por sesión | Sí |

`BoeSessionState` guarda la secuencia saliente, el último número entrante procesado y un **journal**
con los mensajes secuenciados ya codificados. Las ejecuciones que ocurren con el miembro
desconectado también se apuntan en el journal.

**Entrada.** Secuencia 0 = sin secuencia (se acepta). Salto adelante: se acepta. Atrás o repetida:
`Logout` con motivo `!` y se cierra la conexión.

**Login y replay** (todo bajo el lock de la sesión, para que ningún mensaje en vivo se intercale):

```
LoginRequest (+ grupo 0x80 opcional con el último número recibido por unidad)
  → LoginResponse  (LastReceivedSequenceNumber, par unidad/secuencia más alta, eco de grupos)
  → mensajes del journal posteriores al número del cliente
  → ReplayComplete
```

- Sin grupo `0x80`: se asume que el miembro no recibió nada y se reenvía todo.
- `NoUnspecifiedUnitReplay = 1` sin la unidad 1: no se reenvía nada.
- Número por delante del servidor → login rechazado con `Q`; unidad inexistente con número ≠ 0 → `I`.
- New Order / Modify recibidos antes de Replay Complete → rechazados con motivo `y`.

**Login Request.** Se valida la estructura antes que nada: longitud mínima, que cada grupo de
parámetros quepa y coincida con su contenido, un solo grupo `0x80`, un `0x81` por tipo de mensaje,
NoUnspecifiedUnitReplay `0x00`/`0x01`, ninguna unidad repetida y nada sobrante. Si falla →
LoginResponse `M` y cierre. Luego se validan los Return Bitfields contra la tabla *Return Bitfields
Per Message* de la spec (`ReturnBitfieldRules`, p.180+): pedir un campo marcado `-` o en blanco →
`F` con el byte y el bit en el texto. SessionSubID, Username y Password son Alphanumeric: cualquier
otro carácter → `M`. Por eso las contraseñas demo y las que se registran por REST son
alfanuméricas (6-10 caracteres). Cualquier mensaje anterior a un login aceptado, o un segundo Login
Request en la misma conexión → `Logout` `!` y cierre.

**MatchingUnit entrante** (la spec dice "always 0" pero no qué hacer si no lo es):

| Mensaje con MatchingUnit ≠ 0 | Respuesta |
|---|---|
| Login Request (también con secuencia ≠ 0) | LoginResponse `M` y cierre |
| New Order / Modify / Cancel | Order Rejected / User Modify Rejected / Cancel Rejected con `Z` + texto, y aviso en el log |
| Client Heartbeat / Logout Request | solo aviso en el log |

**New Order: campos opcionales.** `NewOrderMessage` conoce los 10 bitfields de la tabla *Input
Bitfields Per Message* (p.171) con la longitud de cada campo (*List of Optional Fields*, p.196), así
que nunca lee desplazado un campo que no implementa. Cada campo tiene un tratamiento:

| Tratamiento | Campos |
|---|---|
| Se lee | ClearingFirm, ClearingAccount, Price, OrdType, TimeInForce, MinQty, MaxFloor, Symbol, Capacity, RoutingInst, Account, PreventMatch, MaturityDate, StrikePrice, PutOrCall, RiskReset, OpenClose, DisplayRange, StopPx, CustomGroupId |
| Se consume e ignora (informativo; se devuelve si se pide) | CMTANumber, SessionEligibility, AttributedQuote, RoutStrategy, RouteDeliveryMethod, ExDestination, EchoText, RoutingFirmID, ClearingOptionalData, ClientIDAttr, FrequentTraderID, Compression, OrderOrigin, ORS, Held |
| Rechazo `Z` (cambia la ejecución y no está implementado) | ExpireTime, TargetPartyID, AuctionId, FloorDestination; ExecInst, DisplayIndicator, PriceType y FloorRoutingInst salvo con su valor por defecto |
| Rechazo (en blanco o reservado en la spec) | el resto de bits, y cualquier bit más allá del bitfield 10 |

**New Order: TimeInForce** (p.212). El simulador no tiene subastas ni sesiones de varios días:

| TimeInForce | Comportamiento |
|---|---|
| `0` Day (por defecto) | Lo que no cruza descansa en el libro |
| `3` IOC | Cruza lo que puede; el resto se cancela: Order Acknowledgment y luego Order Cancelled `N` |
| `4` FOK | Si la liquidez cruzable (sin contar órdenes propias cuando se previene el autocruce) no cubre toda la orden, se cancela sin ejecutar nada (ACK + Order Cancelled `N`); si la cubre, se ejecuta entera |
| `1` GTC | Descansa y pasa de un día al siguiente (ver *Cierre del día*) |
| `6` GTD | Exige ExpireTime futuro (y ExpireTime solo vale con GTD); a esa hora se cancela con Order Cancelled `X` (*Order expired*, barrido cada segundo); mientras tanto pasa de un día a otro como GTC |
| `2` At the Open, `7` At the Close | Order Rejected `Z` "TimeInForce … is not supported by the simulator" (no hay subastas) |
| Otro valor | Order Rejected `Z` "Invalid TimeInForce" |

Las órdenes a mercado son IOC implícitas para órdenes simples (la spec lo dice en el valor `3`):
lo que no ejecuta se cancela igual, en vez de quedarse viva sin estar en el libro.

**Juego de caracteres** (*Data Types*, p.5). `FieldCharset` valida los bytes en bruto de los campos
de texto que se leen: Alpha (`A-Z`, `a-z`), Alphanumeric (más `0-9`), Text (ASCII imprimible) y
ClOrdID (ASCII 33-126 salvo `,` `;` `|` `@` `"`). Tras el primer NUL solo puede haber NUL, así que un
campo rellenado con espacios también se rechaza.

| Mensaje | Campos validados | Respuesta |
|---|---|---|
| Login Request | SessionSubID, Username, Password (Alphanumeric) | LoginResponse `M` |
| New Order | ClOrdID; ClearingFirm (Alpha); Symbol (Alphanumeric); ClearingAccount, Account, RoutingInst (Text) | Order Rejected `Z` |
| Cancel Order | OrigClOrdID, RiskRoot, MassCancelID (Text); ClearingFirm, RoutingFirmID (Alpha) | Cancel Rejected `Z` |
| Modify Order | ClOrdID; OrigClOrdID (Text); ClearingFirm, RoutingFirmID (Alpha) | User Modify Rejected `Z` |

Un campo no soportado tiene prioridad sobre un error de caracteres en el texto del rechazo.

**Cancel Order.** `CancelOrderMessage` solo admite los campos de la tabla *Input Bitfields Per
Message* (ClearingFirm, RiskRoot, MassCancelID, RoutingFirmID, MassCancelInst y SendTime, este
obligatorio); cualquier otro bit o un mensaje más corto que sus campos → Cancel Rejected `Z`.

| Caso | Respuesta |
|---|---|
| Cancel de una orden inexistente, terminada o de otro usuario | Cancel Rejected `O` |
| Orden en un estado que ya no se puede cancelar | Cancel Rejected `J` |
| Mass cancel (OrigClOrdID vacío) inválido según *MassCancelInst* (p.204) | Cancel Rejected `Z` con el motivo |
| Lockout (`L` en el carácter 3) sin filtro `F` y ClearingFirm | Cancel Rejected `Z` |
| RiskRoot que no es un símbolo del simulador | Cancel Rejected `Z` "Invalid RiskRoot" |
| Más de 10 mass cancels idénticos por segundo en la conexión | Cancel Rejected `K` |

En un mass cancel válido el carácter 1 elige el filtro de firma (`A` todas, `F` la ClearingFirm del
mensaje), RiskRoot filtra siempre por símbolo si viene, y el carácter 4 `C` (solo complejas) no
cancela nada porque no hay órdenes complejas. El estilo de confirmación (carácter 2) decide la
respuesta: `M` (por defecto) un Order Cancelled por orden, `S` un único Mass Cancel Acknowledgment
(`0x36`, sin secuencia) con el número de órdenes, `B` ambos. `S`/`B` exigen MassCancelID y `M` lo
exige vacío. "Idénticos" son los que coinciden en RiskRoot, ClearingFirm y los filtros de lockout,
instrumento y GTC (`IdenticalRequestLimiter`, ventana deslizante de 1 s).

**Purge Orders** (`0x47`, Tabla 50). Comparte la lógica del mass cancel (`MassCancelRequest`) con
estas diferencias: filtra también por una lista de hasta 10 CustomGroupID (no compatible con
RiskRoot), acepta MassCancelID con el estilo `M`, el campo MatchingUnit solo admite 0 o 1 y no se
combina con RiskRoot, y añade dos estilos:

| Estilo | Respuesta |
|---|---|
| `M` / `S` / `B` | como en el mass cancel |
| `A` | Mass Cancel Acknowledgment + Purge Notification (`0x63`) con el recuento, la ClearingFirm, el RiskRoot y si hubo lockout |
| `I` | Un Mass Cancel Acknowledgment por unidad (SourceMatchingUnit 1) y el final con 0 |

Rechazos → Purge Rejected (`0x48`, sin secuencia): `Z` con el motivo, `K` con más de 10 purges
idénticos por segundo (mismos CustomGroupID, símbolo, ClearingFirm, MatchingUnit y filtros).

**Lockouts y Reset Risk.** `L` en el carácter 3 de un mass cancel o un purge (exige filtro `F` con
ClearingFirm) bloquea las órdenes nuevas del usuario con esa ClearingFirm, a nivel de RiskRoot si
venía, de cada CustomGroupID si venían, o de toda la ClearingFirm (`RiskLockouts`). Una orden
bloqueada → Order Rejected `s` (RiskRoot) o `f` (ClearingFirm o CustomGroupID). Se desbloquea con
**Reset Risk** (`0x56`) o con el campo RiskReset de un New Order: `S`/`T` RiskRoot, `F`/`E`/`G`
ClearingFirm, `C` CustomGroupID. Sin contadores de riesgo, `S`=`T` y `F`=`E`; sin grupos de EFID,
`G` actúa como `F`. La respuesta es Risk Reset Acknowledgment (`0x57`, sin secuencia):

| Resultado | Caso |
|---|---|
| `Y` | Aplicado |
| `E` | RiskReset vacío o con valores desconocidos; `C` sin CustomGroupID |
| `U` | `S`/`T` sin RiskRoot o con uno que no existe |
| `c` | `F`/`E`/`G`/`C` sin ClearingFirm |
| `M` | TargetMatchingUnit distinto de 0 y 1, o MatchingUnit de cabecera ≠ 0 |
| `y` | Recibido durante el replay |
| espacio | Ignorado: otro reset del mismo tipo y destino en menos de 100 ms |

El reset diario borra los lockouts junto con las órdenes.

**Códigos de motivo del Order Rejected** (*Order Reason Codes*, p.213):

| Caso | Código |
|---|---|
| OrderQty mayor que 999.999 | `M` *Order size exceeded* |
| Símbolo fuera de la lista del simulador | `Y` *Symbol not supported* |
| ClOrdID de otra orden viva | `D` |
| Máximo de órdenes abiertas | `o` |
| Recibido durante el replay | `y` |
| Cualquier otra validación, campo no soportado o error interno | `Z` *Unforeseen reason* + texto |

Order Cancelled usa `U` (petición del usuario, también en los mass cancel) y `N` (IOC/FOK sin
liquidez). El campo opcional Subreason (p.215) solo va en Order Cancelled, si la sesión lo pide:
`A` / `B` / `C` en los mass cancel y purges (nivel EFID, símbolo o CustomGroupID) y `J` en Cancel on
Disconnect. Order Rejected no lo envía, tampoco en los rechazos `f` / `s` por lockout: la spec no dice
qué Subreason los acompaña.

**Mensajes que el simulador no procesa.** La spec solo dice que una violación del protocolo acaba en
`Logout` `!`; nunca se deja un mensaje sin respuesta:

| Mensaje recibido | Respuesta |
|---|---|
| Quote Update (`0x55`) / Quote Update (Short) (`0x59`) | Quote Update Rejected (`0x58`, sin secuencia) `F` *Not enabled for quotes* con el QuoteUpdateID; la sesión sigue |
| Otro tipo de la Tabla 134 sin implementar (New Order Cross, complejas…) | `Logout` `!` "Unsupported message type 0x41 (NEW_ORDER_CROSS)" y cierre |
| Un tipo que solo envía Cboe (Tabla 135) | `Logout` `!` "Cboe-only message type …" y cierre |
| Un tipo que no existe | `Logout` `!` "Unknown message type 0x7F" y cierre |
| Un tipo implementado que no se puede parsear | `Logout` `!` "Malformed message type …" y cierre |

**Orden de las respuestas.** El ACK (o el Order Modified) sale **antes** que las ejecuciones que
provoca la propia orden, y una IOC/FOK termina con su Order Cancelled. Las ejecuciones del agresor
se construyen en el momento del cruce (con su `LeavesQty` de ese instante), `OrderManager` las
aparca y viajan en la respuesta para que `ClientConnectionHandler` las envíe tras el ACK. En
general, mientras se procesa una petición todo lo que va al **mismo usuario** (sus ejecuciones, las
de una Stop suya elegida por ese trade, cancelaciones `V` o recargas `L` de sus otras órdenes) se
aparca en el orden en que se genera y sale después de la respuesta; lo de otros usuarios sale en el
acto.

**Reserva, MinQty y Stop** (List of Optional Fields, p.200-211):

| Campo | Comportamiento |
|---|---|
| MaxFloor | Solo se muestra (y se cruza) esa parte; el libro publicado suma lo visible. Al agotarse se recarga desde la reserva, pasa al final del nivel (lo visible de las demás va antes) y se envía Order Restated `L`. Prohibido en clases propietarias (DJX, RUT, SPX, XSP, VIX) |
| DisplayRange | Cada recarga muestra un valor aleatorio entre MaxFloor − DisplayRange y MaxFloor + DisplayRange, en lotes de un contrato. Exige MaxFloor y debe ser menor que él |
| MinQty | En una IOC, si la liquidez cruzable no llega a MinQty, se cancela sin ejecutar (`N`); en otras órdenes se ignora. No puede superar OrderQty |
| OrdType `3` Stop / `4` Stop Limit | Exigen StopPx (Stop sin Price, Stop Limit con Price) y TimeInForce Day/GTC/GTD. Esperan fuera del libro; un trade nuevo con última venta ≥ StopPx (compra) o ≤ StopPx (venta) los elige, por orden de entrada, y las elecciones encadenan. Elegida, una Stop actúa como orden a mercado y una Stop Limit como limitada a Price. Se pueden cancelar y modificar (StopPx, MaxFloor) antes de elegirse |

**Cierre del día y apagado.** A las **17:30 America/New_York** (horario de verano incluido; la tarea se
reprograma cada día): con Done For Day Restatements activo, cada sesión conectada recibe un Order
Acknowledgment no solicitado (`A` + `D`) por cada GTC/GTD suya que pasa al día siguiente; después
todas reciben `Logout` `E` *End of day*, las Day caducan (sin mensaje), las GTC/GTD siguen en el libro
marcadas como *carried*, los lockouts se levantan y se borran trades y estado de secuencia. Con
Carried Order Restatements activo, el primer login del día recibe, tras el Login Response, un Order
Acknowledgment (`A` + `C`) por cada orden arrastrada. Con cualquiera de los dos activo, un login que
no pida BaseLiquidityIndicator y SubLiquidityIndicator del Order Acknowledgment se rechaza con `F`. Al
apagar el servidor cada sesión recibe `Logout` `A` *Server shutting down* antes del cierre. Al
arrancar, las GTC/GTD de la base de datos vuelven al libro (o a la lista de stops) como carried, las
Day de un día anterior caducan y el generador de OrderID sigue tras el mayor recuperado.

**Heartbeats** (por defecto 1 s / 5 s, como la spec; configurables). `HeartbeatMonitor` revisa cada
200 ms dos marcas de tiempo de `ClientSession`:

- **Salida:** si no se ha enviado *nada* durante el intervalo, envía un Server Heartbeat. Con
  tráfico fluyendo no se envía ninguno.
- **Entrada:** cualquier mensaje recibido cuenta como señal de vida, no solo los Client Heartbeat. El
  reloj arranca en el login. Si pasan 5 s sin recibir nada → `Logout` (`!`, *Heartbeat timeout*) y
  cierre.

Antes del login, la conexión tiene 30 s en total para completar el Login Request, envíe sus bytes al ritmo que
los envíe; si no llega, se cierra sin respuesta. La spec no fija ese plazo: es del simulador
(`connectionTimeout`). Tras el login, el único timeout de lectura es el del monitor, que siempre termina con un
Logout.

### 5.4 Control de Flujo y Límites por Puerto

Cada conexión tiene **tres hilos virtuales**: uno lee el socket, otro procesa y otro escribe, unidos por colas.
Sigue habiendo un único procesador por conexión, así que el orden por sesión, el login-primero y el
chequeo de ClOrdID no cambian.

```
socket ──► lector ──► cola ──► procesador ──► RateLimiter ──► OrderManager ──► respuesta
             │                     │
             └── pausa si hay       └── cada mensaje procesado = 1 confirmado
                 > 1.024 sin confirmar; reanuda con < 960
```

Cuando el lector se pausa nadie vacía el buffer TCP: el buffer de envío del cliente se llena y el
cliente se frena. Ningún mensaje se descarta.

**Salida: un miembro que no lee solo se perjudica a sí mismo.** Nadie escribe en el socket salvo el hilo
escritor de `OutboundQueue`; entregar un mensaje es encolarlo, y encolar nunca espera. Importa porque las
ejecuciones de la orden pasiva se entregan con el lock del símbolo tomado: una escritura bloqueada ahí
pararía el símbolo para todos y, en Java 21, retendría además el hilo portador.

- **Eventos que provocan otros** (ejecuciones, cancelaciones, heartbeats): si hay 8.192 mensajes en cola o una
  escritura lleva 5 s esperando, se cierra la conexión. Los mensajes secuenciados quedan en el journal y se
  recuperan con el replay; los no secuenciados se pierden, como en cualquier desconexión (v3 p.31).
- **Respuestas a sus propias peticiones:** con media cola llena, el procesador espera, sin ningún lock, a que el
  miembro lea. Los mensajes entrantes se acumulan y a los 1.024 se pausa la lectura, como pide la spec.
- **Logout:** sale lo encolado, luego el Logout, y se cierra (v3 p.31). Después del Logout no se acepta nada.
- **Replay:** ocupa un solo puesto en la cola sea cual sea su longitud, porque sus bytes ya están en el journal.

La spec no dice qué hacer con un miembro que deja de leer: los dos límites son del simulador.

| Límite | Spec v2.11.90 | Simulador (defecto) | Escala | Configuración |
|--------|---------------|---------------------|--------|---------------|
| Mensajes sin confirmar → pausar lectura | > 1.024 | > 1.024 | 1:1 | `flowControl(1024, 960)` |
| Reanudar lectura | < 960 | < 960 | 1:1 | `flowControl(1024, 960)` |
| Órdenes abiertas por puerto BOE | 200.000 | **2.000** | **÷100** | `maxOpenOrdersPerSession(2000)` |
| Port / Symbol Order Rate Threshold | 5.000 msg/s | 5.000 msg/s | 1:1 | `PortAttributes.withOrderRateThresholds` |
| Mensajes de salida en cola → desconectar | — | 8.192 | propio del simulador | `outboundQueue(8192, 5000)` |
| Espera de una escritura → desconectar | — | 5 s | propio del simulador | `outboundQueue(8192, 5000)` |
| Mensajes de aplicación por conexión (contrapresión) | — | desactivado (0) | propio del simulador | `rateLimitPerSecond(n)` |

**Por qué se escala el límite de órdenes abiertas.** El valor de la spec está pensado para la
infraestructura de un exchange real; en un simulador que corre en un PC nunca se alcanzaría y el
comportamiento no se podría observar. Se divide entre 100 para reflejar cómo funciona en un
escenario **práctico, no real**: al llegar a 2.000 órdenes abiertas en una sesión BOE, los New Order
se rechazan con `OrderRejected` y motivo `o` (*Max open orders count exceeded*, Order Reason Codes
p.213) hasta que alguna se llena o se cancela. Solo cuentan las órdenes enviadas por sesiones BOE;
las de la API REST y los bots no consumen el cupo.

Los umbrales 1.024/960 **no se escalan**: son por conexión y no dependen de la potencia del
servidor.

**Atributos de puerto** (*BOE Port Attributes*, p.218-221). `PortAttributes` (en `ServerConfiguration`)
lleva los que el simulador modela, con los valores por defecto de la spec:

| Atributo | Defecto | Efecto |
|---|---|---|
| Cancel on Disconnect | All | Al cerrarse una sesión con login, por desconexión o tras cualquier Logout, se cancelan sus órdenes BOE antes de liberar el login (`Day` = solo las Day, `None` = ninguna) con Order Cancelled `U` + Subreason `J`, que queda en el journal para el replay. No aplica al cierre del día ni al apagado |
| Maximum Order Size | 25.000 | OrderQty mayor en New Order o Modify → `M` |
| Port / Symbol Order Rate Threshold | 5.000/s | Ventana de 1 s desde el primer mensaje no de sesión; por encima: New Order → `K`, Modify → se procesa como Cancel, Cancel → se procesa |
| Default MTP Value | ninguno | Sin él solo hay autocruce si las dos órdenes traen PreventMatch |
| Done For Day / Carried Order Restatements | No | Ver *Cierre del día* |
| Cancel on Reject | No | Si se activa, un Modify rechazado sin CancelOrigOnReject cancela la original |
| EFID Risk Reset | Disabled | Reset Risk `F`/`G` → `D`; `E` sigue levantando lockouts autoimpuestos |
| Allowed Clearing Executing Firm IDs | todos | ClearingFirm fuera de la lista → `Z` |
| Default Account / ClearingOptionalData | ninguno | Valor que se aplica si el New Order no lo trae |
| Default Executing Firm ID | ninguno | EFID que se aplica si el New Order no lo trae; en BOEv3 también cubre Cancel y Modify (p.9). Se configura con `BOE_DEFAULT_EFID` (1 a 4 letras) |

Solo afectan a las sesiones BOE: las órdenes de la API REST y de los bots no pasan por un puerto. El
token bucket opcional (`rateLimitPerSecond`) está apagado por defecto: el límite de la spec es el
threshold.

### 5.5 BOEv3: dos dialectos, un motor

BOEv3 (spec v1.1.30) es el protocolo principal; BOEv2 queda congelado en el 8081. Los dos operan sobre el mismo `OrderManager` y el mismo libro: una orden BOEv2 cruza con una BOEv3, y cada lado recibe su ejecución en su propio formato con el mismo ExecID (`CrossProtocolTest`).

**Codec declarativo (`protocol/v3`).** `V3Field` es el diccionario de campos del spec (tipo y longitud); `V3Layout` declara cada mensaje como una lista ordenada de campos con offsets fijos; `V3Message` lee y escribe por campo sobre un buffer Little Endian, y `V3Codec` valida el header de 12 bytes (`B0 E3`, longitud, tipo de 2 bytes, MatchingUnit, SequenceNumber) y la dirección del mensaje. Un header inválido o un mensaje Cboe→miembro enviado por el miembro cierran la conexión sin respuesta (pp.30-31). Los 34 layouts se prueban contra los ejemplos hexadecimales del spec, uno por mensaje.

**Puertos (`V3ConnectionHandler`).**

| Puerto | Por defecto | Replay | Órdenes abiertas |
|---|---|---|---|
| Unitizado (matching unit 1) | 8082 | máx. 1.000 mensajes (Login status `R`) | sin límite (nota de migración 4) |
| Conveniencia | 8083 | sin límite | 2.000 por sesión |
| Secundario inactivo (matching unit 1) | 8084 | sin límite, solo deep replay (`D`) | no acepta órdenes |

`0` en `BOE3_UNITIZED_PORT`, `BOE3_CONVENIENCE_PORT` o `BOE3_SECONDARY_PORT` apaga el puerto. Un hilo virtual lee el socket y otro procesa en orden, unidos por una cola; el mismo `UnacknowledgedMessageGate` de BOEv2 pausa la lectura a 1.024 mensajes sin procesar.

**Sesiones.** La clave de sesión es `dialecto/usuario/subID` (`V3/TRD1/S1`), de modo que una sesión v2 y una v3 del mismo usuario nunca comparten journal ni secuencias. El login también se ocupa por clave: un usuario puede tener a la vez su sesión v2, su sesión v3 y varios SessionSubID; solo se rechaza una segunda conexión con la misma clave (Login Response `B`, sesión en uso). Cada orden guarda la clave de su sesión dueña; ejecuciones, restatements, Done For Day y cancel-on-disconnect llegan solo a esa sesión, con el `OrderEventEncoder` de su dialecto. Si la sesión no está conectada, el mensaje secuenciado queda en el journal para el replay.

**Flujo de órdenes (`OrderEntry`).** Las reglas comunes a los dos dialectos viven en una sola clase: MatchingUnit ≠ 0, Order Rate Threshold (en v3 solo el de puerto: no existe el de símbolo), 10 mass cancels o purges idénticos por segundo, un Reset Risk por tipo cada 100 ms, la llamada al `OrderManager` y el orden de las respuestas. Cada dialecto responde por su `OrderEntryResponder`: `BoeV2Responder` con bitfields, `BoeV3Responder` con layouts fijos. Las peticiones v3 llegan como adaptadores (`V3Requests`) de las mismas interfaces que implementan los mensajes v2; un campo en blanco (NUL) cuenta como ausente.

**Reglas de la migración v2 → v3 (spec p.9) que se aplican:**
- EFID (ClearingFirm) obligatorio en Cancel y Modify, en el mensaje o por el EFID por defecto del puerto (`BOE_DEFAULT_EFID`). Sin ninguno de los dos, Cancel Rejected / Modify Rejected.
- El OrigClOrdID de un Cancel es el ClOrdID del último Modify.
- Cancel Order cancela una orden; Mass Cancel Order es su propio mensaje, con su propio rechazo.
- `InFlight` = mensajes leídos del socket que aún no llegaron al motor (la cola del handler), tanto en respuestas como en eventos.
- `RequestReceivedTime` = momento en que se leyó la petición del socket.
- SequenceNumber 0 en un mensaje del miembro significa "el siguiente".
- Quote Update (larga y corta) se rechaza con `F` (no habilitado para quotes).

**Deep replay (pp.11, 31, 167).** Si el login en el unitizado pide más de 1.000 mensajes, se rechaza con `R`. El miembro recupera el resto en el puerto secundario con `ReplayInstruction` = `D`, y vuelve al unitizado con la secuencia al día:

```
Miembro → 8082  Login (F, unit 1 = 200)      ← Login Response R (1.300 mensajes, el límite es 1.000)
Miembro → 8084  Login (D, unit 1 = 200)      ← Login Response A, mensajes 201..1.500, Replay Complete
Miembro → 8084  Logout Request               ← Logout Response U
Miembro → 8082  Login (F, unit 1 = 1.500)    ← Login Response A, Replay Complete
```

- El secundario comparte las secuencias del unitizado (p.11): lee el mismo journal, sin límite.
- Solo acepta `D`; F, S o R se rechazan con `X`. `D` en el unitizado o en conveniencia también es `X` (p.31). `D` exige el unit 1 en el login (`I` si falta) y conserva el control de `Q`.
- La sesión de deep replay solo lee: verifica la contraseña sin ocupar la sesión del usuario y no se engancha al estado vivo. Puede convivir con la sesión activa en el unitizado, que sigue recibiendo los eventos; al cerrarse no cancela órdenes.
- Cierre: la spec se contradice (p.11 pide al miembro hacer logout y desconecta tras 30 s de inactividad; p.167 muestra un Logout `A` justo después de Replay Complete). Se espera el Logout Request; si no llega en 30 s desde Replay Complete, Logout Response `A` y desconexión. Los heartbeats del cliente no alargan el plazo.
- Una orden o un quote en una sesión de deep replay termina con Logout Response `!` y desconexión.
- Fuera de alcance: el puerto de DR (C), que numera por su cuenta y no repite mensajes del centro primario, y la promoción de un puerto inactivo a activo.

**Trade Cancel or Correct (BOEv3 p.76, BOEv2 p.148).** En Cboe los busts y las correcciones los decide su Trade Desk; aquí lo hace un usuario configurado con `BOE_TRADE_DESK_USER`, por REST (`POST /api/trades/{id}/bust` y `/correct`). Sin esa variable, nadie puede.

```
Trade Desk → POST /api/trades/77/correct {"price": 1.05, "size": 8}
  TradeDesk   valida (existe, no está cancelado, tamaño 1..actual, algo cambia)
              guarda el trade como CORRECTED con 8 @ 1.05
  OrderManager → sesión BOE de cada lado, en su protocolo:
              v3 0x09D4 / v2 0x2D   ExecRefID 77, LastShares 10, LastPx 1.00, CorrectedPrice 1.05, CorrectedSize 8
```

- Cada lado lo recibe en su sesión dueña, como una ejecución, y queda en el journal para el replay. Un lado sin sesión BOE (REST o bots) no recibe nada.
- `LastShares` y `LastPx` son los valores que el miembro vio por última vez: los del fill o los de la última corrección. Un bust lleva `CorrectedPrice` y `CorrectedSize` en 0; una corrección lleva los dos valores nuevos, aunque solo cambie uno.
- La orden no se reabre: conserva `CumQty` y `LeavesQty`, como en Cboe. El miembro decide si vuelve a enviarla.
- El registro del trade cambia de estado (`EXECUTED`, `CORRECTED`, `BUSTED`). Las posiciones REST ignoran los cancelados y usan los valores corregidos, así que coinciden con lo que el miembro vio por BOE.
- En BOEv2, `CorrectedSize` es un campo opcional (byte 4, bit 0x20): solo llega si la sesión lo pidió en sus return bitfields. BOEv3 lo lleva siempre y el mensaje no se puede suprimir por puerto (p.9).

---

## 6. Motor de Matching

### 6.1 Estructura de Datos — OrderBook

```java
// Un OrderBook por símbolo, creado bajo demanda
class OrderBook {
    private final TreeMap<BigDecimal, List<Order>> bids;  // descendente (mejor precio primero)
    private final TreeMap<BigDecimal, List<Order>> asks;  // ascendente  (mejor precio primero)
}
```

Dentro de cada nivel de precio: las órdenes se mantienen en una `List<Order>` en orden de llegada — **FIFO (price-time priority)**.

### 6.2 Ciclo de Matching — processOrder

```
processOrder(Order incoming)
    │
    ├── Stop / Stop Limit sin elegir → a la lista de stops del libro, sin trades
    ├── FOK y la liquidez cruzable < leavesQty → cancel(), sin trades
    ├── IOC con MinQty y la liquidez cruzable < MinQty → cancel(), sin trades
    │
    ├── ¿Puede cruzar? (canMatch)
    │    ├── MARKET → siempre sí
    │    ├── BUY LIMIT → sí si price >= bestAsk
    │    └── SELL LIMIT → sí si price <= bestBid
    │
    ├── SÍ → executeMatching (loop):
    │         ├── Obtiene la mejor contrapartida (FIFO en ese nivel)
    │         ├── Match Trade Prevention (PreventMatch o defecto de puerto, ver abajo)
    │         ├── fillQty = min(aggressiveLeavesQty, passiveLeavesQty)
    │         ├── execPrice = precio de la pasiva (price-time priority)
    │         ├── Crea Trade (aggressorSide = lado de la orden que entra), actualiza leavesQty en ambas
    │         ├── Si pasiva completada → removeOrder(passive)
    │         └── Notifica listeners (WebSocket broadcast)
    │
    ├── IOC, FOK o MARKET con leavesQty > 0 → cancel()
    ├── Si no, leavesQty > 0 y order.isLive() → addOrder(book) (con la parte visible si es reserva)
    └── Si hubo trades → electStops: elige las stops con la nueva última venta, en cascada
```

En cada Order Execution, `BaseLiquidityIndicator` es `R` para el lado `aggressorSide` del trade y `A`
para la orden que estaba en el libro, compre o venda.

**Match Trade Prevention** (PreventMatch, p.207). Dos órdenes del mismo usuario no se cruzan si las
dos tienen instrucción MTP con el mismo nivel (`F` = usuario, `M` = usuario y ClearingFirm) y, si
ambas lo traen, el mismo Trading Group. Una orden sin PreventMatch usa el **defecto de puerto**
`O`+`F` (cancelar la más antigua); con `allowSelfTrade=true` no hay defecto. Manda el modificador de
la orden que entra:

| Modificador | Efecto |
|---|---|
| `N` | Se cancela la entrante |
| `O` | Se cancela la que estaba en el libro y la entrante sigue |
| `B` | Se cancelan las dos |
| `S` | Se cancela la menor; si son iguales, las dos |
| `D` / `d` | Se cancela la menor y la mayor baja en esa cantidad (`D` OrderQty y LeavesQty, `d` solo LeavesQty); iguales → las dos. Si la entrante pide decremento y la del libro es mayor sin pedirlo, se cancelan las dos |

Cada orden cancelada recibe Order Cancelled `V` (*Would wash*) y cada decremento Order Restated `W`;
si afecta a la orden que entra, su aviso va después de su ACK. Una FOK que choca con una propia que
no sea `O` se cancela sin ejecutar. PreventMatch inválido → Order Rejected `Z`.

### 6.3 Sincronización — dos capas con propósitos distintos

**Capa 1 — `MatchingEngine`: un lock por símbolo.** Serializa las *escrituras*.

```java
private final Map<String, Object> symbolLocks = new ConcurrentHashMap<>();

public List<Trade> processOrder(Order order) {
    Object lock = symbolLocks.computeIfAbsent(order.getSymbol(), k -> new Object());
    synchronized (lock) {
        // ... ciclo de matching completo bajo el lock del símbolo
    }
}
```

Hace atómico el ciclo entero —cruzar contra varios niveles, generar trades, actualizar
cantidades— sin serializar símbolos entre sí: `AAPL` y `SPX` no comparten estado, así que su
matching corre en paralelo con contención cero.

**Cancelar y expirar también se deciden bajo ese lock.** Una cancelación compite con las ejecuciones de la
misma orden y solo una puede ganar: `cancelOrder` comprueba el estado, saca la orden del libro y la cancela en
un solo paso. Si una ejecución llegó antes, devuelve `false` y el miembro recibe el rechazo (`J`, demasiado
tarde). Modify comprueba el estado bajo el mismo lock, y una orden cancelada antes de llegar al motor no se
ejecuta. `CancelRaceTest` cruza 20.000 cancelaciones con ejecuciones y exige que la respuesta coincida siempre con
lo ocurrido.

**Capa 2 — `OrderBook`: protege a los *lectores*.** No es redundante con la capa 1: al libro lo leen
consumidores que **no pasan por el motor** —la API REST devolviendo profundidad de mercado, el
`WebSocketService` emitiendo actualizaciones, los bots consultando el mejor bid— mientras el motor escribe.

- **Mejor bid y ask:** dos campos `volatile` que cada escritura vuelve a publicar cuando un nivel aparece o
  desaparece. Leerlos no toma ningún lock.
- **Profundidad y listas de órdenes:** recorren el libro con el read lock de un `StampedLock`.

No hay lectura optimista. Un `TreeMap` no se puede leer mientras otro hilo lo cambia, ni aunque se valide
después: entre `isEmpty()` y `firstKey()` el nivel puede desaparecer, y la excepción salta antes de llegar a
`validate`. `OrderBookReadRaceTest` lo fija con un nivel que aparece y desaparece sin parar.

`OrderBook` es una clase pública y se protege a sí misma en vez de confiar en que todos sus
llamantes pasen antes por el lock del motor.

**El escritor primero.** `StampedLock` no tiene preferencia: un lector nuevo entra aunque haya un
escritor esperando. Con lecturas que se solapan sin pausa (snapshots de profundidad desde REST o
WebSocket), el contador de lectores no llega a cero y el matching se queda esperando: un test de
concurrencia llegó a tardar 579 s con el hilo de matching parado en `acquireWrite`. `OrderBook` cuenta
los escritores en espera; mientras haya uno, los lectores nuevos ceden (`Thread.yield()`) y el
escritor solo espera a los que ya estaban dentro. `OrderBookWriterPriorityTest` lo fija sin depender
del azar: un lector retenido dentro, un escritor en espera y un lector tardío que no debe adelantarse.

**Nada escribe en la red con el lock del símbolo tomado.** Las sesiones BOE encolan en `OutboundQueue` (§5.4) y el
feed WebSocket publica desde un único hilo virtual, en orden. Un cliente WebSocket con más de 1.024 mensajes sin
enviar se desconecta: es preferible a dejarle huecos en los trades sin avisar.

### 6.4 Modify Order — Lógica Spec (p.77)

El Modify Order requiere un orden específico para mantener la integridad del OrderBook:

```
1. Calcular delta:
     delta        = newOrderQty - order.getEffectiveOrderQty()
     newLeavesQty = order.getLeavesQty() + delta
2. Si el modify solo baja la cantidad, cambia MaxFloor y/o cambia StopPx de una Stop sin elegir
   (mismo precio y OrdType, sin subir la cantidad, newLeavesQty > 0)
     → book.updateInPlace (o la Stop sigue en su sitio de la lista): conserva la prioridad → retorna []
3. removeOrder(book)        // ANTES de cambiar el precio (TreeMap key)
4. Si newLeavesQty <= 0 → order.cancel() → retorna []
5. order.modify(newClOrdID, newPrice, newOrdType, newOrderQty, newLeavesQty)
6. Intentar matching al nuevo precio
7. Si leavesQty > 0 → addOrder(book) al final del nivel (pierde la prioridad)
```

Si el modify cruza y llena la orden entera, la respuesta es Order Modified seguido de las
ejecuciones; Order Cancelled se reserva para el caso 4.

Cualquier otro cambio, o un modify sin cambios, pierde la prioridad (p.77). Un MaxFloor o un StopPx
iguales a los actuales no cuentan como cambio. Si cambia MaxFloor, la parte visible se recalcula.
Las Stops pendientes tienen su propio orden de entrada en el libro: una Stop modificada que pierde la
prioridad vuelve a entrar al final.

**Validación en `OrderManager.processModifyOrder`:**

| Caso | Respuesta |
|---|---|
| OrigClOrdID inexistente, terminado o de otro usuario | User Modify Rejected `O` |
| Orden en un estado no modificable | `J` |
| Campo no permitido en la tabla de la p.176 (Side, FrequentTraderID, bits en blanco o reservados, bitfield ≥ 3) | `Z` |
| ExecInst, MaxFloor o StopPx con valor distinto del de por defecto | `Z` "*X is not supported by the simulator*" |
| Falta OrderQty, o Price en una orden limitada; OrdType Stop o desconocido | `Z` |
| ClOrdID nuevo igual al de otra orden viva | `D` |
| ClOrdID reutilizado (igual a OrigClOrdID) sin que el modify solo baje la cantidad | `D` |
| Modificación número 1.296 de la misma orden | `Z`; solo queda cancelarla |

Con `CancelOrigOnReject = Y`, si el modify se rechaza (salvo por `O` o `J`) también se cancela la
orden original: User Modify Rejected seguido de Order Cancelled.

**Por qué este orden:** `OrderBook` usa `TreeMap<BigDecimal, List<Order>>` donde el precio es la clave. Si se actualizara el precio *antes* de remover la orden, el `removeOrder` buscaría en el nivel de precio *nuevo* y no encontraría la orden (todavía está en el nivel *viejo*).

### 6.5 Shadow Fields en Order (soporte a modify sin romper TreeMap)

```java
public class Order {
    private final BigDecimal price;      // precio original (inmutable)

    // Mutable overrides aplicados por Modify Order
    private volatile BigDecimal modifiedPrice;
    private volatile String modifiedClOrdID;
    private volatile OrdType modifiedOrdType;
    private volatile int modifiedOrderQty;  // 0 = no modificado

    public BigDecimal getPrice() {
        return modifiedPrice != null ? modifiedPrice : price;
    }
    public int getEffectiveOrderQty() {
        return modifiedOrderQty > 0 ? modifiedOrderQty : orderQty;
    }
}
```

---

## 7. Ciclo de Vida de una Orden

```
                          [New Order recibida]
                                  │
                    ┌─────────────▼────────────┐
                    │      OrderValidator       │
                    │  - ClOrdID único?         │
                    │  - Side, Symbol, Qty OK?  │
                    │  - Precio para LIMIT?     │
                    └──────┬──────────┬─────────┘
                      OK   │          │ Error
                           │          ▼
                           │   OrderRejected (0x26)
                           │
              ┌────────────▼────────────────┐
              │  order.state = PENDING_NEW   │
              │  orderRepository.saveAsync() │
              └────────────┬────────────────┘
                           │
              ┌────────────▼────────────────┐
              │    matchingEngine.process()  │
              └────────────┬────────────────┘
                           │
               ┌───────────▼───────────────┐
               │  order.acknowledge()       │
               │  order.state = LIVE        │
               │  Envía OrderAck (0x25)     │
               └───────────┬───────────────┘
                           │
           ┌───────────────┼───────────────┐
           │               │               │
      FILL parcial    FILL completo   Sin fill
           │               │               │
   PARTIALLY_FILLED    FILLED           LIVE
     ┌─────┘               │            ┌──┘
     │   Envía             │            │  Permanece en
     │   OrderExec         │            │  OrderBook
     │   (0x2C)       OrderExec         │
     │                (0x2C)            │
     │                                  │
     └──── Modify/Cancel posibles ──────┘
                           │
              [Cancel] → OrderCancelled (0x2A)
              [Modify] → OrderModified  (0x27)
```

**Estados de OrderState:**

| Estado | isActive() | isCancellable() | isLive() | isTerminal() |
|--------|-----------|-----------------|----------|--------------|
| `PENDING_NEW` | false | false | false | false |
| `LIVE` | true | true | true | false |
| `PARTIALLY_FILLED` | true | true | true | false |
| `FILLED` | false | false | false | true |
| `CANCELLED` | false | false | false | true |
| `REJECTED` | false | false | false | true |
| `EXPIRED` | false | false | false | true |
| `PENDING_CANCEL` | false | true | false | false |
| `PENDING_REPLACE` | false | true | false | false |

> `isActive()` devuelve `true` solo para `LIVE` y `PARTIALLY_FILLED`. Importa porque
> `processModifyOrder` rechaza la modificación si `!order.getState().isActive()`.
> `PENDING_CANCEL` y `PENDING_REPLACE` están declarados en el enum pero no se usan en el flujo actual.

---

## 8. Persistencia — RocksDB

### 8.1 Arquitectura Write-Behind

```
OrderManager / TradeService
       │
       │  orderRepository.saveAsync(order)
       │
       ▼
┌──────────────────────┐
│  OrderRepository     │
│  LinkedBlockingQueue │  ← hot path no bloqueado
│  (write-behind)      │
└──────────────────────┘
       │ hilo background
       ▼
┌──────────────────────┐
│  RocksDBManager      │
│  - orders CF         │
│  - trades CF         │
│  - sessions CF       │
│  - users CF          │
│  - config CF         │
└──────────────────────┘
```

**Ventaja:** el matching engine y el dispatcher nunca esperan I/O de disco. La confirmación va al cliente (OrderAck) antes de que la persistencia se complete.

El hilo consumidor es un hilo virtual (`order-persist`) y no escribe de una en una:

```java
public void saveAsync(Order order) {
    if (!writeQueue.offer(order)) {
        save(order);                      // cola llena → escritura síncrona
    }
}

private void runAsyncWriter() {
    List<Order> batch = new ArrayList<>(256);
    while (asyncRunning) {
        Order first = writeQueue.poll(1, TimeUnit.MILLISECONDS);
        if (first == null) continue;
        batch.add(first);
        writeQueue.drainTo(batch, 255);   // hasta 256 por flush
        flushBatch(batch);
        batch.clear();
    }
    flushRemaining();
}
```

**Batching adaptativo:** `drainTo` agrupa lo que haya en cola en un `WriteBatch` de RocksDB,
mucho más eficiente que N escrituras sueltas. El lote se forma solo bajo carga: si llega una
orden aislada, `flushBatch` detecta `size() == 1` y hace un `put` normal.

**Backpressure en vez de pérdida:** si la cola se llena, `saveAsync` no descarta la orden ni
deja crecer la cola sin límite — el productor paga el coste de escribir él mismo. Bajo
saturación el sistema se ralentiza; no pierde datos.

**Parada limpia:** `stopAsyncPersistence()` interrumpe el hilo, espera hasta 5 s y drena lo que
quede pendiente con `flushRemaining()`.

**Trade-off:** se confirma al cliente antes de que la orden esté en disco, así que un crash
abrupto puede perder lo que quedara en cola. Aceptable en un simulador; en producción harían
falta WAL con `fsync` síncrono para las órdenes, dejando write-behind solo para lo que tolera
pérdida (estadísticas, sesiones).

### 8.2 Column Families

Seis column families (la `default` más cinco propias), declaradas en `RocksDBManager`. Al abrir una base creada por una versión anterior, las que ya no se declaran (`messages`, `audit`) se eliminan. Los valores se serializan con
**Jackson a JSON UTF-8** (`SerializationUtil`), no a un formato binario: el contenido de la
base de datos es legible directamente, lo que resulta útil al depurar.

| Column Family | Prefijo de clave | Valor |
|---------------|------------------|-------|
| `orders` | `order:<clOrdID>` | `PersistedOrder` |
| `trades` | `trade:<tradeId>` | `PersistedTrade` |
| `sessions` | `session:<…>` | `PersistedSession` |
| `users` | `user:<username>` | `PersistedUser` (hash BCrypt) |
| `config` | `stats:<fecha>` | `PersistedStatistics` |
| `default` | — | sin uso |

> Las estadísticas comparten la column family `config`. Es intencionado: así **sobreviven al
> reset diario**, que limpia `trades` y `sessions` pero conserva `users`
> y `config`.

#### Índices secundarios

RocksDB solo busca por clave exacta o por prefijo, así que los índices se escriben a mano como
entradas adicionales cuyo valor es el ID de la entrada principal:

```
trades:    trade-symbol:<symbol>:<ts>    trade-user:<username>:<ts>    trade-date:<fecha>:<ts>
messages:  user:<username>:<ts>   type:<0xNN>:<ts>   date:<fecha>:<ts>   conn:<id>:<ts>
```

Cada trade genera cinco escrituras: la principal más cuatro de índice (símbolo, comprador,
vendedor y fecha). El timestamp al final de la clave garantiza unicidad y, al coincidir el
orden lexicográfico con el cronológico, devuelve los resultados ya ordenados por tiempo.

#### Compatibilidad al añadir una column family

`RocksDB.open` se invoca con `setCreateMissingColumnFamilies(true)`, de modo que añadir una
column family nueva a la lista de descriptores la crea automáticamente sobre una base de datos
existente. No hace falta migración.

---

## 9. REST API y WebSocket

### 9.1 Endpoints

**Puerto:** 9091

| Grupo | Método | Path | Auth | Descripción |
|-------|--------|------|------|-------------|
| Sistema | GET | `/api/health` | No | Estado del servidor |
| Símbolos | GET | `/api/symbols` | No | Símbolos disponibles |
| Símbolos | GET | `/api/symbols/{symbol}` | No | Market data de un símbolo |
| Auth | POST | `/api/auth/register` | No | Registrar usuario |
| Auth | POST | `/api/auth/login` | Basic | Validar credenciales |
| Órdenes | POST | `/api/orders` | Basic | Crear orden |
| Órdenes | GET | `/api/orders/active` | Basic | Órdenes activas del usuario |
| Órdenes | GET | `/api/orders/{clOrdID}` | Basic | Detalle de una orden |
| Órdenes | DELETE | `/api/orders/{clOrdID}` | Basic | Cancelar orden |
| Posiciones | GET | `/api/positions` | Basic | Posiciones del usuario |
| Posiciones | GET | `/api/positions/{symbol}` | Basic | Posición por símbolo |
| Trades | GET | `/api/trades/my` | Basic | Mis trades |
| Trades | GET | `/api/trades/recent` | Basic | Trades recientes (mercado) |
| Trades | GET | `/api/trades/symbol/{symbol}` | Basic | Trades por símbolo |
| Simulador | GET | `/api/simulator/status` | Sí | Estado del simulador |
| Simulador | GET | `/api/simulator/bots` | Sí | Lista de bots |
| Simulador | POST | `/api/simulator/bots/{id}/start` | Sí | Iniciar bot |
| Simulador | POST | `/api/simulator/bots/{id}/stop` | Sí | Detener bot |
| Simulador | POST | `/api/simulator/start` | Sí | Iniciar todos los bots |
| Simulador | POST | `/api/simulator/stop` | Sí | Detener todos los bots |
| Docs | GET | `/api/docs` | No | Scalar UI (OpenAPI) |

> Los filtros `before` registrados son `/api/orders*`, `/api/positions*`, `/api/trades*`,
> `/api/simulator*` y `/api/auth/me`. Cuando la autenticación falla, el filtro responde 401 y llama a
> `ctx.skipRemainingHandlers()`, así que el handler de la ruta no llega a ejecutarse.

### 9.2 WebSocket Feed

**Endpoint:** `ws://localhost:9091/ws/feed`

Eventos emitidos en tiempo real:

```json
// Trade ejecutado: público, para los suscritos al símbolo
{ "type": "trade", "symbol": "AAPL", "price": 150.50, "quantity": 100, "timestamp": 1234567890 }

// Order book update: público, para los suscritos al símbolo
{ "type": "orderbook", "symbol": "AAPL", "bids": [...], "asks": [...] }

// Cambio de estado de orden: solo para su dueño
{ "type": "order_status", "clOrdID": "ABC123", "state": "FILLED" }
```

El dueño se identifica con el mensaje `{"action":"login","username":"…","password":"…"}`. Va como mensaje
porque un navegador no puede poner cabeceras en un WebSocket y una URL acaba en los logs. Un login fallido
cierra la conexión.

### 9.3 Autenticación

**HTTP Basic Auth** en todos los endpoints autenticados:

```
Authorization: Basic base64(username:password)
```

Credenciales demo (modo `DEMO_MODE=true`):
- `TRD1` / `Pass1234`
- `TRD2` / `Pass5678`

---

## 10. Bots de Trading

Tres estrategias ejecutan en hilos virtuales paralelos:

| Bot | Estrategia | Descripción |
|-----|-----------|-------------|
| `MarketMakerStrategy` | Provee liquidez | Coloca bids y asks dentro del spread; ajusta según P&L |
| `TrendFollowerStrategy` | Sigue tendencia | Detecta momentum de precio; compra en uptrend, vende en downtrend |
| `RandomTraderStrategy` | Ruido aleatorio | Órdenes aleatorias para simular mercado activo |

Cada bot llama directamente a `OrderManager.processNewOrder(msg, username)` dentro del proceso —construye un `NewOrderMessage` y usa la sobrecarga pensada para REST, sin pasar por HTTP—, de modo que recorre la misma validación, matching y persistencia que cualquier otra orden. Los tres arrancan automáticamente cuando `marketSimulatorEnabled` está activo (valor por defecto).

---

## 11. Decisiones de Diseño Clave

### 11.1 Java 21 Virtual Threads

**Decisión:** un VThread por conexión TCP, I/O bloqueante.  
**Alternativa considerada:** NIO non-blocking con Selector loop (Netty style).  
**Por qué VThreads:** código más simple y legible, sin callback hell, sin CompletableFuture chains. Java 21 garantiza que el scheduler mapea VThreads a OS threads eficientemente. En pruebas acepta 500 conexiones TCP simultáneas, sin rechazar ninguna. Esa prueba mide capacidad, sin login ni órdenes: el P99 del ACK (< 5 ms) se mide aparte, con 10 sesiones enviando órdenes (§12.3).

### 11.2 Sealed Class Hierarchy + Pattern Matching

**Decisión:** `BoeProtocolMessage` como sealed class con dos ramas: `SessionMessage` y `ApplicationMessage`.  
**Por qué:** el compilador verifica exhaustividad del switch. Agregar un nuevo tipo de mensaje requiere actualizar el switch — la omisión es un error de compilación, no un bug silencioso en runtime.

### 11.3 Dos Capas de Sincronización

**Decisión:** `synchronized` sobre un lock por símbolo en `MatchingEngine` para las escrituras,
y, dentro de `OrderBook`, mejores precios `volatile` y un `StampedLock` para las demás lecturas.

**Por qué el lock por símbolo:** `AAPL` y `SPX` no comparten estado; serializar su matching no
aporta nada y cuesta throughput. Dentro de un mismo símbolo, en cambio, el matching *tiene* que
ser secuencial: si dos órdenes cruzan en paralelo, el orden de llegada deja de determinar quién
ejecuta primero y la prioridad precio-tiempo pierde su significado. Los exchanges reales
tampoco paralelizan dentro de un símbolo — paralelizan entre símbolos.

**Por qué además el `StampedLock`:** el libro lo leen consumidores que no pasan por el motor
(REST, WebSocket, bots) y esas lecturas concurren con las escrituras del matching. La más frecuente,
el mejor bid o ask, no toma ningún lock.

Detalle completo y limitación conocida en §6.3.

### 11.4 TreeMap para OrderBook

**Decisión:** `TreeMap<BigDecimal, List<Order>>` ordenado por precio.  
**Por qué:** El mejor precio es `firstKey()`, O(log n) solo cuando un nivel aparece o desaparece; leerlo es O(1). Insertar un nivel nuevo es O(log n). La alternativa (PriorityQueue) no permite acceso eficiente a un nivel ya existente.

### 11.5 Write-Behind Queue para Persistencia

**Decisión:** `LinkedBlockingQueue` consumida por un thread background hacia RocksDB.  
**Por qué:** el hot path (matching + ACK al cliente) nunca espera disco. El trade-off: en un crash abrupto se pueden perder las últimas escrituras en cola. Aceptable en un simulador; en producción se usaría WAL + fsync.

### 11.6 Shadow Fields en Order para Modify

**Decisión:** campos `modifiedPrice`, `modifiedClOrdID`, etc. en vez de mutar los campos `final`.  
**Por qué:** los campos originales son `final` para garantizar que el `OrderBook` puede remover la orden al precio correcto. El getter efectivo devuelve el campo modificado si existe, el original si no. Esto hace el Modify Order seguro respecto al TreeMap.

---

## 12. Testing

### 12.1 Suite

`mvn test` corre la suite completa con sockets reales en loopback: wire format contra los ejemplos
hexadecimales de las dos specs, sesiones v2 y v3, motor de matching, persistencia, API y WebSocket.
Las cifras de tests y cobertura salen de Surefire y SonarCloud en cada PR, no de este documento.

### 12.2 Cobertura del Motor de Matching

Repartida en siete clases, cubre las invariantes que hacen correcto a un motor de órdenes:

**`MatchingEnginePriorityTest`** — prioridad precio-tiempo:
FIFO dentro de un nivel de precio, mejor precio primero entre niveles, precio de ejecución
igual al de la orden pasiva (mejora de precio para el agresor), barrido de varios niveles,
fills parciales que dejan remanente en el libro, órdenes MARKET, y aislamiento entre símbolos.

**`MatchingEngineSelfTradeTest`** — prevención de wash trades:
la orden pasiva propia se cancela y la agresiva continúa contra la siguiente contrapartida
ajena; con `allowSelfTrade=true` el cruce sí se ejecuta.

**`MatchingEngineMtpTest`** — PreventMatch: defecto de puerto con aviso `V`, `N`, `B`, `S` (también
iguales), `D` con la entrante mayor y con la del libro mayor, `D` contra una mayor sin decremento, `d`,
nivel `M` con distinta ClearingFirm, Trading Group distinto, sin defecto de puerto y FOK.

**`MatchingEngineModifyTest`** — Modify Order (§6.4):
el reprecio mueve la orden entre niveles sin dejar fantasmas y **la orden sigue siendo
cancelable después**, que es la regresión concreta que aparecería si se actualizara el precio
antes de removerla del `TreeMap`. Cubre también la lógica de delta sobre `leavesQty` en ambos
sentidos, la auto-cancelación cuando el delta la deja en cero, el reprecio agresivo que cruza y la
prioridad temporal: bajar la cantidad, cambiar MaxFloor o el StopPx de una Stop sin elegir (solos o combinados) la conservan; aumentar la cantidad, reprecio, combinarlos con otros cambios o un modify sin cambios la pierden.

**`MatchingEngineTimeInForceTest`** — TimeInForce y lado agresor:
IOC con resto cancelado y sin contrapartida, FOK que no ejecuta nada si no hay liquidez para toda la
orden (sin contar las propias) y que barre varios niveles si la hay, orden a mercado como IOC
implícita, Day que descansa, y `aggressorSide` del trade igual al lado de la orden entrante.

**`MatchingEngineReserveStopTest`** — reserva (solo se publica MaxFloor, recarga con `L`, lo visible
de las demás va antes, DisplayRange), MinQty en IOC, Stop de compra elegida por la última venta que
opera como mercado, Stop Limit de venta que se queda en el libro, Stop elegida sin liquidez (`N`),
cascada de elecciones, que solo un trade nuevo elija, y cancelar/modificar una Stop pendiente.

**`MatchingEngineConcurrencyTest`** — las dos capas de bloqueo (§6.3):
símbolos distintos procesados en paralelo mantienen sus libros aislados; agresores concurrentes
sobre el mismo símbolo casan exactamente `min(oferta, demanda)` sin que ninguna orden ejecute
más de su cantidad —la invariante que rompería un lock mal puesto—; y lectores concurrentes
(`getBestBid`, `getSnapshot`, `size`) sobre el libro durante 500 escrituras no observan estado
inconsistente ni lanzan excepciones.

De extremo a extremo, sobre sockets reales: `V3OrderEntryTest` (dos sesiones v3 contra el motor real) y
`CrossProtocolTest` (una orden v2 contra una v3, en los dos sentidos).

### 12.3 Load Test Runner

```bash
mvn test-compile
java -cp "target/test-classes:target/classes:$(mvn -q dependency:build-classpath \
    -DincludeScope=test -Dmdep.outputFile=/dev/stdout)" \
    com.boe.simulator.load.LoadTestRunner \
    --tcp=500 --logins=100 --rest=5000 --ack-sessions=10 --ack-orders=90
```

| Fase | Métrica | Criterio |
|------|---------|---------|
| 1 — TCP Capacity | Conexiones aceptadas | ≥ 500 simultáneas |
| 2 — BOE Login | Login rate | ≥ 200 logins/seg |
| 3 — REST API | Throughput | ≥ 800 req/seg |
| 4 — Order Ack Latency | P99, con las sesiones de `--ack-sessions` (10), no con las 500 de la fase 1 | < 5ms (usando `NewOrderMessage` spec-compliant) |
| 5 — Memory Stability | Heap growth | < 200 MB por 10,000 órdenes (repartidas en sesiones de ≤ `--max-open`, 2.000 por defecto) |

---

## 13. Estructura del Proyecto

```
TitaniumBOE-Sim/
├── src/main/java/com/boe/simulator/
│   ├── protocol/
│   │   ├── message/          # 20 clases de mensajes BOE (sealed hierarchy)
│   │   ├── types/            # Enums de dominio (Side, OrdType, Capacity…)
│   │   └── serialization/    # BoeMessageSerializer
│   ├── server/
│   │   ├── CboeServer.java           # Servidor TCP principal
│   │   ├── connection/               # ClientConnectionHandler por sesión
│   │   ├── matching/                 # MatchingEngine, OrderBook, Trade
│   │   ├── order/                    # OrderManager, Order, OrderValidator
│   │   ├── auth/                     # AuthenticationService (BCrypt)
│   │   ├── session/                  # ClientSession, ClientSessionManager
│   │   ├── heartbeat/                # HeartbeatMonitor
│   │   ├── ratelimit/                # RateLimiter
│   │   └── persistence/              # RocksDB (repos + services + models)
│   ├── api/
│   │   ├── RestApiServer.java        # Javalin setup + OpenAPI
│   │   ├── controller/               # Controladores REST
│   │   ├── service/                  # Servicios de aplicación
│   │   ├── websocket/                # WebSocketHandler + WebSocketService
│   │   ├── dto/                      # Request/Response DTOs
│   │   └── middleware/               # Auth, CORS, Error filters
│   └── bot/
│       ├── BotManager.java
│       └── strategy/                 # MarketMaker, TrendFollower, Random
├── src/test/
│   └── java/com/boe/simulator/
│       ├── protocol/                 # Wire format tests
│       ├── server/                   # Engine, auth, session tests
│       └── load/                     # LoadTestRunner (manual)
├── docs/
│   ├── ARCHITECTURE.md               # Este documento
│   ├── API_DOCUMENTATION.md          # Referencia REST completa
│   └── BOE Protocol Specification - Quick Reference.md
├── Dockerfile
├── docker-compose.yml
└── pom.xml
```

---

*Documento mantenido junto al código — si el comportamiento cambia, actualizar esta descripción.*
