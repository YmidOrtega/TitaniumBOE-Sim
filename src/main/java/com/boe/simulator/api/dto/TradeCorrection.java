package com.boe.simulator.api.dto;

import java.math.BigDecimal;

import com.fasterxml.jackson.annotation.JsonProperty;

/** A null field keeps the trade's current value. */
public record TradeCorrection(
        @JsonProperty("price") BigDecimal price,
        @JsonProperty("size") Integer size
) {}
