package com.boe.simulator.server.matching;

import com.boe.simulator.api.websocket.WebSocketService;
import com.boe.simulator.protocol.types.OrdType;
import com.boe.simulator.protocol.types.PreventMatch;
import com.boe.simulator.protocol.types.Side;
import com.boe.simulator.protocol.types.TimeInForce;
import com.boe.simulator.server.order.Order;
import com.boe.simulator.server.order.OrderRepository;
import com.boe.simulator.server.order.OrderState;

import java.math.BigDecimal;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.logging.Level;
import java.util.logging.Logger;

public class MatchingEngine {
    private static final Logger LOGGER = Logger.getLogger(MatchingEngine.class.getName());

    public static final byte CANCEL_NO_LIQUIDITY = (byte) 'N';
    public static final byte CANCEL_WOULD_WASH = (byte) 'V';
    public static final byte RESTATED_WASH = (byte) 'W';
    public static final byte RESTATED_RELOAD = (byte) 'L';

    private final Random random = new Random();

    private final Map<String, OrderBook> orderBooks;
    private final Map<String, Object> symbolLocks;
    private final OrderRepository orderRepository;
    private final TradeRepository tradeRepository;
    private final AtomicLong tradeIdGenerator;
    private final List<MatchingEventListener> eventListeners;
    private volatile PreventMatch defaultMtp;
    private final AtomicLong totalMatches;
    private final AtomicLong totalTradeVolume;
    private WebSocketService webSocketService;

    public MatchingEngine(OrderRepository orderRepository, TradeRepository tradeRepository) {
        this(orderRepository, tradeRepository, false);
    }

    public MatchingEngine(OrderRepository orderRepository, TradeRepository tradeRepository, boolean allowSelfTrade) {
        this.orderBooks = new ConcurrentHashMap<>();
        this.symbolLocks = new ConcurrentHashMap<>();
        this.orderRepository = orderRepository;
        this.tradeRepository = tradeRepository;
        this.tradeIdGenerator = new AtomicLong(1000000);
        this.eventListeners = new ArrayList<>();
        this.defaultMtp = allowSelfTrade ? null : PreventMatch.PORT_DEFAULT;
        this.totalMatches = new AtomicLong(0);
        this.totalTradeVolume = new AtomicLong(0);

        LOGGER.info(() -> "MatchingEngine initialized (Self-trade: " + allowSelfTrade + ")");
    }

    public void setWebSocketService(WebSocketService webSocketService) {
        this.webSocketService = webSocketService;
    }

    public List<Trade> processOrder(Order order) {
        String symbol = order.getSymbol();
        Object symbolLock = symbolLocks.computeIfAbsent(symbol, k -> new Object());

        synchronized (symbolLock) {
            if (!order.getState().isActive()) return List.of(); // cancelled before it got here
            OrderBook book = orderBooks.computeIfAbsent(symbol, OrderBook::new);
            if (order.isPendingStop()) {
                book.addStop(order);
                return List.of();
            }
            List<Trade> trades = executeIncoming(order, book);
            if (!trades.isEmpty()) electStops(book);
            return trades;
        }
    }

    private List<Trade> executeIncoming(Order order, OrderBook book) {
        List<Trade> trades = new ArrayList<>();
        boolean immediate = order.getTimeInForce().isImmediate() || isMarketLike(order);

        if (order.getTimeInForce() == TimeInForce.FOK && fillableQuantity(order, book) < order.getLeavesQty()) {
            order.cancel(CANCEL_NO_LIQUIDITY);
            return trades;
        }
        if (order.getTimeInForce() == TimeInForce.IOC && order.getMinQty() > 0 && fillableQuantity(order, book) < order.getMinQty()) {
            order.cancel(CANCEL_NO_LIQUIDITY);
            return trades;
        }

        if (canMatch(order, book)) trades = executeMatching(order, book);

        if (immediate && order.getLeavesQty() > 0 && order.getState().isCancellable()) {
            order.cancel(CANCEL_NO_LIQUIDITY);
        } else if (order.getLeavesQty() > 0 && order.isLive()) {
            if (order.isReserve()) order.reloadDisplay(nextDisplay(order));
            book.addOrder(order);
            notifyOrderAdded(order, book);

            if (LOGGER.isLoggable(Level.FINE)) {
                LOGGER.log(Level.FINE, "Order added to book: {0} ({1} @ {2})",
                        new Object[]{order.getClOrdID(), order.getLeavesQty(), order.getPrice()});
            }
        }
        return trades;
    }

    private void electStops(OrderBook book) {
        BigDecimal lastPrice = book.getLastTradePrice();
        while (lastPrice != null) {
            List<Order> elected = book.takeElectedStops(lastPrice);
            boolean traded = false;
            for (Order stop : elected) {
                if (!stop.getState().isActive()) continue;
                stop.elect();
                LOGGER.log(Level.INFO, "Stop order elected: {0} (StopPx {1}, last sale {2})",
                        new Object[]{stop.getClOrdID(), stop.getStopPx(), lastPrice});
                traded |= !executeIncoming(stop, book).isEmpty();
                if (stop.getState() == OrderState.CANCELLED) notifyOrderCancelled(stop, stop.getCancelReason(), book);
            }
            if (!traded) return;
            lastPrice = book.getLastTradePrice();
        }
    }

    private static boolean isMarketLike(Order order) {
        return order.getOrdType() == OrdType.MARKET || (order.getOrdType() == OrdType.STOP && order.isStopElected());
    }

    private int nextDisplay(Order order) {
        if (order.getDisplayRange() <= 0) return order.getMaxFloor();
        return order.getMaxFloor() - order.getDisplayRange() + random.nextInt(2 * order.getDisplayRange() + 1);
    }

    public List<Trade> modifyOrder(Order order, String newClOrdID, BigDecimal newPrice,
                                   com.boe.simulator.protocol.types.OrdType newOrdType,
                                   int newOrderQty) {
        return modifyOrder(order, newClOrdID, newPrice, newOrdType, newOrderQty, null, null);
    }

    public List<Trade> modifyOrder(Order order, String newClOrdID, BigDecimal newPrice,
                                   com.boe.simulator.protocol.types.OrdType newOrdType,
                                   int newOrderQty, Integer newMaxFloor, BigDecimal newStopPx) {
        String symbol = order.getSymbol();
        Object symbolLock = symbolLocks.computeIfAbsent(symbol, k -> new Object());

        synchronized (symbolLock) {
            if (!order.getState().isActive()) throw new IllegalStateException("Order not modifiable in state: " + order.getState());
            OrderBook book = orderBooks.computeIfAbsent(symbol, OrderBook::new);

            int currentQty = order.getEffectiveOrderQty();
            int delta       = newOrderQty - currentQty;
            int newLeavesQty = order.getLeavesQty() + delta;

            boolean pendingStop = book.hasStop(order);
            boolean samePrice = newPrice == null || order.getPrice() == null || newPrice.compareTo(order.getPrice()) == 0;
            boolean sameOrdType = newOrdType == null || newOrdType == order.getOrdType();
            boolean maxFloorChanged = newMaxFloor != null && newMaxFloor != order.getMaxFloor();
            boolean stopPxChanged = newStopPx != null && pendingStop && newStopPx.compareTo(order.getStopPx()) != 0;
            boolean keepsPriority = newLeavesQty > 0 && delta <= 0 && samePrice && sameOrdType
                    && (delta < 0 || maxFloorChanged || stopPxChanged);

            Runnable change = () -> {
                order.modify(newClOrdID, newPrice, newOrdType, newOrderQty, newLeavesQty);
                order.modifyReserveAndStop(newMaxFloor != null ? newMaxFloor : -1, newStopPx);
                if (maxFloorChanged && order.isReserve()) order.reloadDisplay(nextDisplay(order));
            };
            if (keepsPriority) {
                if (pendingStop) change.run();
                else book.updateInPlace(order, change);
                return List.of();
            }

            if (pendingStop) book.removeStop(order);

            if (!pendingStop) {
                book.removeOrder(order);
                notifyOrderRemoved(order, book);
            }

            if (newLeavesQty <= 0) {
                order.cancel();
                LOGGER.log(Level.INFO, "Modify auto-cancelled order {0} (leavesQty would be {1})",
                        new Object[]{order.getClOrdID(), newLeavesQty});
                return List.of();
            }

            change.run();
            if (order.isPendingStop()) {
                book.addStop(order);
                return List.of();
            }

            List<Trade> trades = executeIncoming(order, book);
            if (!trades.isEmpty()) electStops(book);
            return trades;
        }
    }

    public void restore(Order order) {
        Object symbolLock = symbolLocks.computeIfAbsent(order.getSymbol(), k -> new Object());
        synchronized (symbolLock) {
            OrderBook book = orderBooks.computeIfAbsent(order.getSymbol(), OrderBook::new);
            if (order.isPendingStop()) {
                book.addStop(order);
            } else if (order.getPrice() != null && order.getLeavesQty() > 0) {
                if (order.isReserve()) order.reloadDisplay(nextDisplay(order));
                book.addOrder(order);
            }
        }
    }

    /** False when a fill, or another cancel, got there first: the order is then left as it is. */
    public boolean cancelOrder(Order order) {
        return close(order, order::cancel);
    }

    public boolean cancelOrder(Order order, byte reason) {
        return close(order, () -> order.cancel(reason));
    }

    public boolean expireOrder(Order order) {
        return close(order, order::expire);
    }

    /** Leaves the book and changes state in one step under the symbol lock, so no fill can land in between. */
    private boolean close(Order order, Runnable transition) {
        synchronized (symbolLocks.computeIfAbsent(order.getSymbol(), k -> new Object())) {
            if (!order.getState().isCancellable()) return false;
            OrderBook book = orderBooks.get(order.getSymbol());
            boolean removed = book != null && (book.removeOrder(order) || book.removeStop(order));
            transition.run();
            if (removed) notifyOrderRemoved(order, book);
            return true;
        }
    }

    private boolean canMatch(Order incomingOrder, OrderBook book) {
        if (isMarketLike(incomingOrder)) return true;

        BigDecimal incomingPrice = incomingOrder.getPrice();
        if (incomingPrice == null) return false;

        if (incomingOrder.getSide() == Side.BUY) {
            BigDecimal bestAsk = book.getBestAsk();
            return bestAsk != null && incomingPrice.compareTo(bestAsk) >= 0;
        } else { // Sell
            BigDecimal bestBid = book.getBestBid();
            return bestBid != null && incomingPrice.compareTo(bestBid) <= 0;
        }
    }

    private int fillableQuantity(Order order, OrderBook book) {
        int needed = order.getLeavesQty();
        int available = 0;
        for (Order resting : book.getOppositeOrders(order.getSide())) {
            if (!isPriceAcceptable(order, resting.getPrice())) break;
            if (!resting.getState().isActive()) continue;
            PreventMatch prevention = preventionBetween(order, resting);
            if (prevention != null) {
                if (prevention.modifier() == PreventMatch.CANCEL_OLDEST) continue;
                break;
            }
            available += resting.getLeavesQty();
            if (available >= needed) break;
        }
        return available;
    }

    private static boolean isPriceAcceptable(Order incoming, BigDecimal restingPrice) {
        if (isMarketLike(incoming)) return true;
        if (incoming.getPrice() == null) return false;
        int cmp = incoming.getPrice().compareTo(restingPrice);
        return incoming.getSide() == Side.BUY ? cmp >= 0 : cmp <= 0;
    }

    private List<Trade> executeMatching(Order aggressiveOrder, OrderBook book) {
        List<Trade> trades = new ArrayList<>();

        while (aggressiveOrder.getLeavesQty() > 0 && canMatch(aggressiveOrder, book)) {
            Order passiveOrder = book.bestOrder(aggressiveOrder.getSide() == Side.BUY ? Side.SELL : Side.BUY);
            if (passiveOrder == null) break;

            if (!passiveOrder.getState().isActive()) {
                book.removeOrder(passiveOrder);
                continue;
            }

            PreventMatch prevention = preventionBetween(aggressiveOrder, passiveOrder);
            if (prevention != null) {
                if (applyPrevention(prevention, aggressiveOrder, passiveOrder, book)) break;
                continue;
            }

            int fillQty = Math.min(aggressiveOrder.getLeavesQty(), passiveOrder.getDisplayQty());

            BigDecimal execPrice = passiveOrder.getPrice();

            Trade trade = createTrade(aggressiveOrder, passiveOrder, fillQty, execPrice);
            trades.add(trade);

            aggressiveOrder.fill(fillQty, execPrice);
            passiveOrder.fill(fillQty, execPrice);

            book.setLastTradePrice(execPrice);

            orderRepository.saveAsync(passiveOrder);
            tradeRepository.saveAsync(trade);

            notifyTradeExecuted(trade, book);

            if (passiveOrder.getLeavesQty() == 0) book.removeOrder(passiveOrder);
            else if (passiveOrder.isReserve() && passiveOrder.getDisplayQty() == 0) {
                passiveOrder.reloadDisplay(nextDisplay(passiveOrder));
                book.requeue(passiveOrder);
                notifyOrderRestated(passiveOrder, RESTATED_RELOAD, false, book);
            }

            totalMatches.incrementAndGet();
            totalTradeVolume.addAndGet(fillQty);

            LOGGER.log(Level.INFO, "Trade executed: {0} x {1} @ {2}", new Object[]{
                    trade.getSymbol(),
                    fillQty,
                    execPrice
            });
        }

        return trades;
    }

    // Default MTP Value port attribute (p.220); null = none
    public void setDefaultMtp(PreventMatch defaultMtp) {
        this.defaultMtp = defaultMtp;
    }

    private PreventMatch effectivePreventMatch(Order order) {
        return order.getPreventMatch() != null ? order.getPreventMatch() : defaultMtp;
    }

    private PreventMatch preventionBetween(Order inbound, Order resting) {
        PreventMatch in = effectivePreventMatch(inbound);
        PreventMatch rest = effectivePreventMatch(resting);
        if (in == null || rest == null || in.level() != rest.level()) return null;
        if (inbound.getUsername() == null || !inbound.getUsername().equals(resting.getUsername())) return null;
        if (in.level() == PreventMatch.EFID_LEVEL && !Objects.equals(inbound.getClearingFirm(), resting.getClearingFirm())) return null;
        if (in.tradingGroup() != 0 && rest.tradingGroup() != 0 && in.tradingGroup() != rest.tradingGroup()) return null;
        return in;
    }

    private boolean applyPrevention(PreventMatch prevention, Order inbound, Order resting, OrderBook book) {
        int inQty = inbound.getLeavesQty();
        int restQty = resting.getLeavesQty();
        boolean cancelInbound = false;
        boolean cancelResting = false;
        int decrementInbound = 0;
        int decrementResting = 0;

        switch (prevention.modifier()) {
            case PreventMatch.CANCEL_NEWEST -> cancelInbound = true;
            case PreventMatch.CANCEL_OLDEST -> cancelResting = true;
            case PreventMatch.CANCEL_SMALLEST -> {
                cancelInbound = inQty <= restQty;
                cancelResting = restQty <= inQty;
            }
            case PreventMatch.DECREMENT, PreventMatch.DECREMENT_LEAVES_ONLY -> {
                PreventMatch restingPrevention = effectivePreventMatch(resting);
                if (inQty == restQty || (restQty > inQty && !restingPrevention.decrements())) {
                    cancelInbound = cancelResting = true;
                } else if (inQty < restQty) {
                    cancelInbound = true;
                    decrementResting = inQty;
                } else {
                    cancelResting = true;
                    decrementInbound = restQty;
                }
            }
            default -> cancelInbound = cancelResting = true;
        }
        LOGGER.log(Level.INFO, "Match trade prevention {0}: inbound {1}, resting {2}",
                new Object[]{prevention.modifier(), inbound.getClOrdID(), resting.getClOrdID()});

        boolean orderQtyToo = prevention.modifier() == PreventMatch.DECREMENT;
        if (cancelResting) {
            book.removeOrder(resting);
            resting.cancel(CANCEL_WOULD_WASH);
            orderRepository.saveAsync(resting);
            notifyOrderCancelled(resting, CANCEL_WOULD_WASH, book);
        }
        if (decrementResting > 0) {
            int qty = decrementResting;
            book.updateInPlace(resting, () -> resting.decrement(qty, orderQtyToo));
            orderRepository.saveAsync(resting);
            notifyOrderRestated(resting, RESTATED_WASH, false, book);
        }
        if (decrementInbound > 0) {
            inbound.decrement(decrementInbound, orderQtyToo);
            notifyOrderRestated(inbound, RESTATED_WASH, true, book);
        }
        if (cancelInbound) inbound.cancel(CANCEL_WOULD_WASH);
        return cancelInbound;
    }

    private Trade createTrade(Order aggressive, Order passive, int qty, BigDecimal price) {
        long tradeId = tradeIdGenerator.getAndIncrement();

        boolean aggressiveIsBuy = aggressive.getSide() == Side.BUY;

        return Trade.builder()
                .tradeId(tradeId)
                .symbol(aggressive.getSymbol())
                .buyOrderId(aggressiveIsBuy ? aggressive.getOrderID() : passive.getOrderID())
                .buyClOrdID(aggressiveIsBuy ? aggressive.getClOrdID() : passive.getClOrdID())
                .buyUsername(aggressiveIsBuy ? aggressive.getUsername() : passive.getUsername())
                .sellOrderId(aggressiveIsBuy ? passive.getOrderID() : aggressive.getOrderID())
                .sellClOrdID(aggressiveIsBuy ? passive.getClOrdID() : aggressive.getClOrdID())
                .sellUsername(aggressiveIsBuy ? passive.getUsername() : aggressive.getUsername())
                .quantity(qty)
                .price(price)
                .matchingUnit(aggressive.getMatchingUnit())
                .clearingFirm(aggressive.getClearingFirm())
                .aggressorSide(aggressive.getSide())
                .build();
    }

    public Optional<OrderBook> getOrderBook(String symbol) {
        return Optional.ofNullable(orderBooks.get(symbol));
    }

    public void addEventListener(MatchingEventListener listener) {
        eventListeners.add(listener);
    }

    private void notifyTradeExecuted(Trade trade, OrderBook book) {
        for (MatchingEventListener listener : eventListeners) {
            try {
                listener.onTradeExecuted(trade, book);
            } catch (Exception e) {
                LOGGER.log(Level.WARNING, "Error notifying listener", e);
            }
        }
    }

    private void notifyOrderCancelled(Order order, byte reason, OrderBook book) {
        for (MatchingEventListener listener : eventListeners) {
            try {
                listener.onOrderCancelled(order, reason, book);
            } catch (Exception e) {
                LOGGER.log(Level.WARNING, "Error notifying listener", e);
            }
        }
        if (webSocketService != null) webSocketService.broadcastOrderBookUpdate(order.getSymbol(), book, 10);
    }

    private void notifyOrderRestated(Order order, byte reason, boolean incoming, OrderBook book) {
        for (MatchingEventListener listener : eventListeners) {
            try {
                listener.onOrderRestated(order, reason, incoming, book);
            } catch (Exception e) {
                LOGGER.log(Level.WARNING, "Error notifying listener", e);
            }
        }
    }

    private void notifyOrderAdded(Order order, OrderBook book) {
        eventListeners.forEach(listener -> listener.onOrderAdded(order, book));

        if (webSocketService != null) webSocketService.broadcastOrderBookUpdate(order.getSymbol(), book, 10);
    }

    private void notifyOrderRemoved(Order order, OrderBook book) {
        eventListeners.forEach(listener -> listener.onOrderRemoved(order, book));

        if (webSocketService != null) webSocketService.broadcastOrderBookUpdate(order.getSymbol(), book, 10);
    }

    public long getTotalMatches() {
        return totalMatches.get();
    }

    public int getTotalOrdersInBooks() {
        return orderBooks.values().stream()
                .mapToInt(OrderBook::size)
                .sum();
    }

    public void reset() {
        orderBooks.clear();
        totalMatches.set(0);
        totalTradeVolume.set(0);
        LOGGER.info("MatchingEngine reset: all order books cleared");
    }

    public void printStatistics() {
        LOGGER.info("========== Matching Engine Statistics ==========");
        LOGGER.log(Level.INFO, "Active Symbols: {0}", orderBooks.size());
        LOGGER.log(Level.INFO, "Total Orders in Books: {0}", getTotalOrdersInBooks());
        LOGGER.log(Level.INFO, "Total Matches: {0}", totalMatches.get());
        LOGGER.log(Level.INFO, "Total Trade Volume: {0}", totalTradeVolume.get());
        LOGGER.info("===============================================");
    }

    public interface MatchingEventListener {
        default void onTradeExecuted(Trade trade, OrderBook book) {}
        default void onOrderAdded(Order order, OrderBook book) {}
        default void onOrderRemoved(Order order, OrderBook book) {}
        default void onOrderCancelled(Order order, byte reason, OrderBook book) {}
        default void onOrderRestated(Order order, byte reason, boolean incoming, OrderBook book) {}
    }
}