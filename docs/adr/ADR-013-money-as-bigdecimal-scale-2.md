# ADR-013: Money is a record over BigDecimal, always two decimal places, no silent rounding

- Status: Accepted
- Date: 2026-11-30

## Context
Money needs exact arithmetic. Binary floating point cannot represent 0.10 exactly (`0.1 + 0.2 != 0.3`), and `BigDecimal.equals` treats `10` and `10.00` as different because it compares the scale as well as the value.

## Decision
- `Money(BigDecimal amount, Currency currency)` is an immutable record. The compact constructor normalises the amount to exactly two decimal places, so `equals` and `hashCode` behave.
- An amount that really needs more than two decimals (for example `1.005`) is **rejected**, not rounded. A payment of 10.005 is a caller bug, and rounding it silently would hide the bug.
- Rounding happens only where a calculation produces extra digits (interest, fees): `Money.rounded` and `Money.times` use banker's rounding (`RoundingMode.HALF_EVEN`), where an exact tie goes to the even cent, so repeated rounding does not drift upward.
- Adding or comparing two currencies is a `BusinessRuleException` (HTTP 422).
- Stored as `NUMERIC(19,2)`. CAD and USD both have two decimals. A currency with another number of decimals (JPY, BHD) would need `SCALE` to become a property of the currency; out of scope for now.
- JSON carries amounts as numbers. The request DTO binds to `BigDecimal` so the text `25.50` is never converted through `double`.

## Consequences
- `Money` values can be compared with `equals`, used as map keys and asserted directly in tests.
- A small amount of ceremony compared with C#'s built-in `decimal`.
