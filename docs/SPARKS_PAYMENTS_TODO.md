# Sparks payments: what's left to decide and do

Parked on 4 November 2026. Nothing here is built yet.

## The model we settled on

- Users buy Sparks (1 Spark = $0.01). That money is Alline's revenue.
- **Purchased Sparks** can be spent on Alline features or gifted. They can never be cashed out.
- **Earned Sparks** (gifts received, paid messages, mini-app sales) can be cashed out:
  - at least 10,000 Sparks,
  - after a 14-day hold (longer, about 30 days, for new accounts and first cash-outs),
  - after an identity check, paid to a bank account in the verified person's own name.
- Alline keeps 30% of earnings. Show "You keep 70%" when Sparks are earned, not only at cash-out.
- Say clearly at purchase: Sparks can't be exchanged back for money.

## Providers

| Part | Candidate | Status |
|---|---|---|
| Selling Sparks | **Paddle** (already set up for Plus) | Paddle allows Sparks as credits for in-app features. They refused users earning and cashing out. Needs re-asking with the structure below. |
| Paying earners | **Payoneer Mass Payouts** | Armenia appears supported as a place to receive. Unconfirmed whether an Armenian sole trader can send, plus fees. |
| Rejected | Xsolla | User decision: feels like a gaming hub. Also doesn't pay end users. |
| Not possible | Stripe | Not available to Armenian businesses without a foreign company. |
| Not possible | Payoneer Checkout | Reportedly needs a Hong Kong company and about $10–20k a month in sales. |

## To do

1. **Email Paddle again** (sellers@paddle.com, from the account's address):
   > Purchased Sparks are closed-loop credits spent on in-app features and can never be cashed out. Separately, we run a creator program: we pay creators and mini-app developers a share of our own revenue through Payoneer, based on Sparks spent on their content. Is that acceptable?
2. **Request a Payoneer Mass Payouts demo** and ask:
   - Can an Armenian sole trader send mass payouts, and to which countries?
   - What are the fees?
   - Do they handle identity checks and tax forms for recipients?
3. **Free legal check:** email the Central Bank of Armenia and ask whether earned, cash-outable credits count as e-money when a licensed foreign provider holds and pays the funds.
4. **Only after written yeses:** build cash-out in `server/src/sparks.ts`, with two balances (purchased and earned), holds, identity gate, and anti-fraud limits on new accounts and gifts between linked accounts.
5. **When real purchases open:** run `resetTestSparks()` and remove `/sparks/test-purchase`.
6. **Update Terms and the refund policy:** Sparks have no cash value, purchased Sparks are non-refundable except where the law requires.

## Risks to design against

- Stolen card → buy Sparks → gift to own second account → cash out. Countered by identity checks, name-matched payouts, holds and velocity limits.
- Card chargebacks can arrive months after a purchase. Keep a reserve.
- The payout account has to belong to an adult. Alisa Pashayan is the registered seller.
