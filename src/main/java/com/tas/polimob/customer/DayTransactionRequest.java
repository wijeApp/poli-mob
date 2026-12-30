package com.tas.polimob.customer;

import java.math.BigDecimal;

public record DayTransactionRequest(BigDecimal amount, String geoLocation) {
}
