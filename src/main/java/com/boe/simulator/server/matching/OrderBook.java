package com.boe.simulator.server.matching;

import com.boe.simulator.protocol.types.Side;
import com.boe.simulator.server.order.Order;

import java.math.BigDecimal;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.StampedLock;
import java.util.logging.Level;
import java.util.logging.Logger;

@SuppressWarnings("java:S3078")
public class OrderBook {
    private static final Logger LOGGER = Logger.getLogger(OrderBook.class.getName());

    private final String symbol;
    private final StampedLock lock = new StampedLock();
    private final AtomicInteger waitingWriters = new AtomicInteger();

    /**
     * Each price level keeps its orders in arrival order. A LinkedHashSet (Order has identity equality) makes
     * cancel, fill and requeue O(1) at any depth, where a LinkedList had to walk the level to find the order.
     */
    private final TreeMap<BigDecimal, LinkedHashSet<Order>> bids;

    private final TreeMap<BigDecimal, LinkedHashSet<Order>> asks;

    private final Map<Long, Order> orderIndex;

    private final List<Order> stops = new ArrayList<>();
    private final Map<Order, Long> stopPriority = new IdentityHashMap<>();
    private long nextStopPriority;

    private volatile BigDecimal lastTradePrice;
    private volatile int totalBidQuantity;
    private volatile int totalAskQuantity;

    public OrderBook(String symbol) {
        this.symbol = symbol;
        this.bids = new TreeMap<>(Comparator.reverseOrder());
        this.asks = new TreeMap<>();
        this.orderIndex = new ConcurrentHashMap<>();
        this.totalBidQuantity = 0;
        this.totalAskQuantity = 0;
    }

    /** StampedLock lets new readers barge past a waiting writer; a stream of book readers could stall matching. */
    private long writeLock() {
        long stamp = lock.tryWriteLock();
        if (stamp != 0L) return stamp;
        waitingWriters.incrementAndGet();
        try {
            return lock.writeLock();
        } finally {
            waitingWriters.decrementAndGet();
        }
    }

    /** Readers yield to a waiting writer, which then waits only for the readers already inside. */
    private long readLock() {
        while (waitingWriters.get() > 0) Thread.yield();
        return lock.readLock();
    }

    private BigDecimal bestBidUnlocked() { return bids.isEmpty() ? null : bids.firstKey(); }
    private BigDecimal bestAskUnlocked() { return asks.isEmpty() ? null : asks.firstKey(); }

    public void addOrder(Order order) {
        if (!symbol.equals(order.getSymbol())) throw new IllegalArgumentException("Order symbol mismatch");

        BigDecimal price = order.getPrice();
        if (price == null) {
            LOGGER.warning(() -> "Cannot add market order to book: " + order.getClOrdID());
            return;
        }

        long stamp = writeLock();
        try {
            TreeMap<BigDecimal, LinkedHashSet<Order>> side = order.getSide() == Side.BUY ? bids : asks;
            side.computeIfAbsent(price, k -> new LinkedHashSet<>()).add(order);
            orderIndex.put(order.getOrderID(), order);

            if (order.getSide() == Side.BUY) totalBidQuantity += order.getLeavesQty();
            else totalAskQuantity += order.getLeavesQty();
        } finally {
            lock.unlockWrite(stamp);
        }

        LOGGER.log(Level.FINE, "Added order to book: {0} @ {1}", new Object[]{order.getClOrdID(), price});
    }

    public boolean removeOrder(Order order) {
        long stamp = writeLock();
        try {
            Order removed = orderIndex.remove(order.getOrderID());
            if (removed == null) return false;

            BigDecimal price = order.getPrice();
            TreeMap<BigDecimal, LinkedHashSet<Order>> side = order.getSide() == Side.BUY ? bids : asks;

            LinkedHashSet<Order> level = side.get(price);
            if (level != null) {
                boolean success = level.remove(order);
                if (level.isEmpty()) side.remove(price);

                if (order.getSide() == Side.BUY) totalBidQuantity -= order.getLeavesQty();
                else totalAskQuantity -= order.getLeavesQty();

                LOGGER.log(Level.FINE, "Removed order from book: {0}", order.getClOrdID());
                return success;
            }
            return false;
        } finally {
            lock.unlockWrite(stamp);
        }
    }

    public void updateInPlace(Order order, Runnable change) {
        long stamp = writeLock();
        try {
            boolean resting = orderIndex.containsKey(order.getOrderID());
            if (resting) adjustTotal(order, -order.getLeavesQty());
            change.run();
            if (resting) adjustTotal(order, order.getLeavesQty());
        } finally {
            lock.unlockWrite(stamp);
        }
    }

    private void adjustTotal(Order order, int qty) {
        if (order.getSide() == Side.BUY) totalBidQuantity += qty;
        else totalAskQuantity += qty;
    }

    public BigDecimal getBestBid() {
        long stamp = lock.tryOptimisticRead();
        BigDecimal result = bestBidUnlocked();
        if (!lock.validate(stamp)) {
            stamp = readLock();
            try { result = bestBidUnlocked(); } finally { lock.unlockRead(stamp); }
        }
        return result;
    }

    public BigDecimal getBestAsk() {
        long stamp = lock.tryOptimisticRead();
        BigDecimal result = bestAskUnlocked();
        if (!lock.validate(stamp)) {
            stamp = readLock();
            try { result = bestAskUnlocked(); } finally { lock.unlockRead(stamp); }
        }
        return result;
    }

    public BigDecimal getSpread() {
        long stamp = readLock();
        try {
            BigDecimal bid = bestBidUnlocked();
            BigDecimal ask = bestAskUnlocked();
            return (bid == null || ask == null) ? null : ask.subtract(bid);
        } finally {
            lock.unlockRead(stamp);
        }
    }

    /** The order with time priority at the best price of a side, without copying the level; null when the side is empty. */
    public Order bestOrder(Side side) {
        long stamp = readLock();
        try {
            TreeMap<BigDecimal, LinkedHashSet<Order>> book = side == Side.BUY ? bids : asks;
            return book.isEmpty() ? null : book.firstEntry().getValue().getFirst();
        } finally {
            lock.unlockRead(stamp);
        }
    }

    public List<Order> getTopBidOrders() {
        long stamp = readLock();
        try {
            BigDecimal bestBid = bestBidUnlocked();
            if (bestBid == null) return List.of();
            return new ArrayList<>(bids.get(bestBid));
        } finally {
            lock.unlockRead(stamp);
        }
    }

    public List<Order> getTopAskOrders() {
        long stamp = readLock();
        try {
            BigDecimal bestAsk = bestAskUnlocked();
            if (bestAsk == null) return List.of();
            return new ArrayList<>(asks.get(bestAsk));
        } finally {
            lock.unlockRead(stamp);
        }
    }

    public void addStop(Order order) {
        long stamp = writeLock();
        try {
            stops.add(order);
            stopPriority.put(order, nextStopPriority++);
        } finally {
            lock.unlockWrite(stamp);
        }
    }

    public boolean removeStop(Order order) {
        long stamp = writeLock();
        try {
            stopPriority.remove(order);
            return stops.remove(order);
        } finally {
            lock.unlockWrite(stamp);
        }
    }

    public boolean hasStop(Order order) {
        long stamp = readLock();
        try {
            return stops.contains(order);
        } finally {
            lock.unlockRead(stamp);
        }
    }

    public List<Order> takeElectedStops(BigDecimal lastPrice) {
        long stamp = writeLock();
        try {
            List<Order> elected = new ArrayList<>();
            for (Order stop : stops) {
                int cmp = lastPrice.compareTo(stop.getStopPx());
                if (stop.getSide() == Side.BUY ? cmp >= 0 : cmp <= 0) elected.add(stop);
            }
            elected.sort(Comparator.comparingLong(stopPriority::get));
            stops.removeAll(elected);
            elected.forEach(stopPriority::remove);
            return elected;
        } finally {
            lock.unlockWrite(stamp);
        }
    }

    public void requeue(Order order) {
        long stamp = writeLock();
        try {
            LinkedHashSet<Order> level = (order.getSide() == Side.BUY ? bids : asks).get(order.getPrice());
            if (level != null && level.remove(order)) level.add(order);
        } finally {
            lock.unlockWrite(stamp);
        }
    }

    public List<Order> getOppositeOrders(Side side) {
        long stamp = readLock();
        try {
            TreeMap<BigDecimal, LinkedHashSet<Order>> opposite = side == Side.BUY ? asks : bids;
            List<Order> orders = new ArrayList<>();
            opposite.values().forEach(orders::addAll);
            return orders;
        } finally {
            lock.unlockRead(stamp);
        }
    }

    public boolean isEmpty() {
        long stamp = lock.tryOptimisticRead();
        boolean result = bids.isEmpty() && asks.isEmpty();
        if (!lock.validate(stamp)) {
            stamp = readLock();
            try { result = bids.isEmpty() && asks.isEmpty(); } finally { lock.unlockRead(stamp); }
        }
        return result;
    }

    public int size() {
        return orderIndex.size();
    }

    public BookSnapshot getSnapshot(int depth) {
        long stamp = readLock();
        try {
            List<PriceLevel> bidLevels = new ArrayList<>();
            List<PriceLevel> askLevels = new ArrayList<>();

            int count = 0;
            for (Map.Entry<BigDecimal, LinkedHashSet<Order>> entry : bids.entrySet()) {
                if (count++ >= depth) break;
                int totalQty = entry.getValue().stream().mapToInt(Order::getDisplayQty).sum();
                bidLevels.add(new PriceLevel(entry.getKey(), totalQty, entry.getValue().size()));
            }

            count = 0;
            for (Map.Entry<BigDecimal, LinkedHashSet<Order>> entry : asks.entrySet()) {
                if (count++ >= depth) break;
                int totalQty = entry.getValue().stream().mapToInt(Order::getDisplayQty).sum();
                askLevels.add(new PriceLevel(entry.getKey(), totalQty, entry.getValue().size()));
            }

            return new BookSnapshot(symbol, bidLevels, askLevels, lastTradePrice);
        } finally {
            lock.unlockRead(stamp);
        }
    }

    public String getSymbol() { return symbol; }
    public BigDecimal getLastTradePrice() { return lastTradePrice; }
    public int getTotalBidQuantity() { return totalBidQuantity; }
    public int getTotalAskQuantity() { return totalAskQuantity; }

    public void setLastTradePrice(BigDecimal price) {
        this.lastTradePrice = price;
    }

    @Override
    public String toString() {
        return String.format("OrderBook[%s]{bid=%s, ask=%s, orders=%d}",
                symbol, getBestBid(), getBestAsk(), size());
    }

    public record PriceLevel(BigDecimal price, int quantity, int orderCount) {
        @Override
        public String toString() {
            return String.format("%s x %d (%d orders)", price, quantity, orderCount);
        }
    }

    public record BookSnapshot(
            String symbol,
            List<PriceLevel> bids,
            List<PriceLevel> asks,
            BigDecimal lastTradePrice
    ) {
    }
}