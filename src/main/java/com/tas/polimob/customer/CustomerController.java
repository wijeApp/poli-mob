package com.tas.polimob.customer;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/customers")
public class CustomerController {

	private final JdbcTemplate jdbcTemplate;

	public CustomerController(JdbcTemplate jdbcTemplate) {
		this.jdbcTemplate = jdbcTemplate;
	}

	@GetMapping
	public ResponseEntity<Customer> findByPoliCode(@RequestParam String poliCode) {
		String code = poliCode.trim();
		if (code.isEmpty() || code.length() > 100) {
			return ResponseEntity.badRequest().build();
		}
		List<Customer> result = jdbcTemplate.query(
				"SELECT poli_code FROM dbo.POLI_CUS_MASTER WHERE poli_code = ?",
				(rs, rowNum) -> new Customer(rs.getString("poli_code")),
				code);
		return result.isEmpty() ? ResponseEntity.notFound().build() : ResponseEntity.ok(result.get(0));
	}

	@PostMapping("/{poliCode}/day-transactions")
	@Transactional
	public ResponseEntity<Map<String, String>> recordDayTransaction(@PathVariable String poliCode,
			@RequestBody DayTransactionRequest request) {
		String code = poliCode.trim();
		BigDecimal amount = request.amount();
		String geo = request.geoLocation() == null ? null : request.geoLocation().trim();
		if (code.isEmpty() || code.length() > 20) {
			return error(HttpStatus.BAD_REQUEST, "Invalid POLI code");
		}
		if (amount != null
				&& (amount.signum() <= 0 || amount.scale() > 2 || amount.precision() - amount.scale() > 16)) {
			return error(HttpStatus.BAD_REQUEST, "Amount must be greater than 0 with up to 2 decimals");
		}
		if (geo != null && (geo.isEmpty() || geo.length() > 100)) {
			return error(HttpStatus.BAD_REQUEST, "Invalid location");
		}

		List<BigDecimal> masterAmounts = jdbcTemplate.query(
				"SELECT amt FROM dbo.POLI_CUS_MASTER WHERE poli_code = ?",
				(rs, rowNum) -> rs.getBigDecimal("amt"), code);
		if (masterAmounts.isEmpty()) {
			return error(HttpStatus.NOT_FOUND, "Customer " + code + " not found");
		}
		if (amount == null) {
			amount = masterAmounts.get(0);
			if (amount == null || amount.signum() <= 0) {
				return error(HttpStatus.BAD_REQUEST, "Customer " + code + " has no default amount. Enter an amount");
			}
		}

		// UPDLOCK/HOLDLOCK keeps two concurrent scans from both inserting for the same day.
		int inserted = jdbcTemplate.update("""
				INSERT INTO dbo.CUS_DAY_TRANS (POL_NO, AMT, GEO_LOCATION)
				SELECT ?, ?, ?
				WHERE NOT EXISTS (
				    SELECT 1 FROM dbo.CUS_DAY_TRANS WITH (UPDLOCK, HOLDLOCK)
				    WHERE POL_NO = ?
				      AND TRN_DATE >= CAST(CAST(SYSDATETIME() AS date) AS datetime2)
				      AND TRN_DATE < DATEADD(day, 1, CAST(CAST(SYSDATETIME() AS date) AS datetime2)))
				""", code, amount, geo, code);
		if (inserted == 0) {
			return error(HttpStatus.CONFLICT, "Customer " + code + " already recorded today");
		}
		return ResponseEntity.status(HttpStatus.CREATED).body(Map.of("message", "Saved"));
	}

	private static ResponseEntity<Map<String, String>> error(HttpStatus status, String message) {
		return ResponseEntity.status(status).body(Map.of("message", message));
	}
}
