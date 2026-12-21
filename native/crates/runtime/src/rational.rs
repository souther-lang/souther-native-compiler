//! A `Rational` as generated code holds one: an address, and behind it a layout only this file
//! reads.
//!
//! A `Rational` has no external form, so no host is ever handed one and none reads behind it: it
//! is made and read by generated code and by this runtime, between which it is an address for the
//! reason a `Decimal` is one. What a value is and what each operation answers is
//! `souther_exact`'s [`Ratio`], which the WebAssembly runtime answers with too, and what is here is
//! where one is kept and how an operation that answers nothing says so, as the `Decimal`'s do, by
//! answering whether it wrote its value (`kernels`), so that which reason the run ends for is read
//! off the call and not decided here.
//!
//! A [`Failure`] is one of two, and each is answered as what it is ([`written`]). A value with no
//! place is answered as nothing written, and what that means is the call's: the reason its
//! contract names, a whole number no `Int` holds say, or the run with no room where it names none,
//! as a sum does. The run having no room for what the answer needed is not a value at all, and is
//! answered as that, which ends the run as `RUN_NO_ROOM` whatever the call names. Every operation
//! `souther_exact` answers an [`Exact`] for answers a [`Settled`], whichever of them can run out of
//! room today: the type is what it promises, and a narrower contract here would end the process
//! the day an upstream release used the room the type already gave it.
//!
//! The layout, in the arena and aligned to a slot as everything there is: the power of two in the
//! first slot, the power of five in the second, the sign times how many bytes the numerator is in
//! the third, how many bytes the denominator is in the fourth, and the numerator's bytes and then
//! the denominator's after them, each little end first and with no zero byte at the top.

use crate::collection::{Hash, hash_of_parts};
use crate::decimal::{Decimal, amount, decimal_of, rounding};
use crate::{Bool, Comparison, Count, Settled, Value, souther_alloc};
use souther_exact::{Exact, Failure, Magnitude, Ratio};
use souther_native_abi::SLOT;

/// A `Rational`, as the functions here take and answer one: an address, a type of its own for the
/// reason [`crate::Text`] is.
#[repr(C)]
pub struct Rational {
    _opaque: [u8; 0],
}

/// Where the power of two is.
const TWOS: usize = 0;
/// Where the power of five is.
const FIVES: usize = SLOT as usize;
/// Where the sign times the count of the numerator's bytes is.
const SIGNED_NUMERATOR: usize = 2 * SLOT as usize;
/// Where the count of the denominator's bytes is.
const DENOMINATOR_LENGTH: usize = 3 * SLOT as usize;
/// Where the numerator's bytes start.
const BYTES: usize = 4 * SLOT as usize;

/// What `souther_exact` answered, as generated code is told it: the answer made into what it is
/// held as and written through `out`, where there is one, and which of the two failures it was
/// where there is not. `out` is written only where the answer is.
///
/// # Safety
///
/// `out` is room for a `U`.
unsafe fn written<T, U>(result: Exact<T>, made: impl FnOnce(T) -> U, out: *mut U) -> Settled {
    match result {
        Ok(answer) => {
            unsafe { out.write(made(answer)) };
            Settled::WROTE
        }
        Err(Failure::NoPlace) => Settled::NO_PLACE,
        Err(Failure::NoRoom) => Settled::NO_ROOM,
    }
}

/// A `Rational` holding this value, in room the arena answered: the one way one is written.
fn rational_of(ratio: &Ratio) -> *mut Rational {
    let (negative, numerator, denominator, twos, fives) = ratio.parts();
    numerator.with_le_bytes(|numerator| {
        denominator.with_le_bytes(|denominator| {
            let numerator_length =
                i64::try_from(numerator.len()).expect("a magnitude is shorter than an Int");
            let denominator_length =
                i64::try_from(denominator.len()).expect("a magnitude is shorter than an Int");
            let at = souther_alloc(Count(BYTES as i64 + numerator_length + denominator_length));
            unsafe {
                at.add(TWOS).cast::<i64>().write(twos);
                at.add(FIVES).cast::<i64>().write(fives);
                at.add(SIGNED_NUMERATOR).cast::<i64>().write(if negative {
                    -numerator_length
                } else {
                    numerator_length
                });
                at.add(DENOMINATOR_LENGTH)
                    .cast::<i64>()
                    .write(denominator_length);
                at.add(BYTES)
                    .copy_from_nonoverlapping(numerator.as_ptr(), numerator.len());
                at.add(BYTES + numerator.len())
                    .copy_from_nonoverlapping(denominator.as_ptr(), denominator.len());
            }
            at.cast()
        })
    })
}

/// What the arena holds of a `Rational`, as it was written: the four slots and the bytes of the
/// numerator and the denominator after them.
///
/// Each value has one form and [`rational_of`] writes it one way, so two of these are equal where
/// the values are, and nothing need be built to say so.
///
/// # Safety
///
/// As [`ratio`].
unsafe fn kept<'a>(at: *const Rational) -> &'a [u8] {
    let at = at.cast::<u8>();
    unsafe {
        let numerator_length = at.add(SIGNED_NUMERATOR).cast::<i64>().read().unsigned_abs();
        let denominator_length = at.add(DENOMINATOR_LENGTH).cast::<i64>().read() as u64;
        std::slice::from_raw_parts(
            at,
            BYTES + numerator_length as usize + denominator_length as usize,
        )
    }
}

/// The value a `Rational` holds.
///
/// # Safety
///
/// `at` is one [`rational_of`] answered, and the scope it was made in is still open.
unsafe fn ratio(at: *const Rational) -> Ratio {
    let at = at.cast::<u8>();
    unsafe {
        let signed = at.add(SIGNED_NUMERATOR).cast::<i64>().read();
        let numerator_length = signed.unsigned_abs() as usize;
        let denominator_length = at.add(DENOMINATOR_LENGTH).cast::<i64>().read() as usize;
        let numerator = std::slice::from_raw_parts(at.add(BYTES), numerator_length);
        let denominator =
            std::slice::from_raw_parts(at.add(BYTES + numerator_length), denominator_length);
        // Trusted because every cell of one was written from the parts of a value.
        Ratio::from_trusted_parts(
            signed < 0,
            Magnitude::of_le_bytes(numerator),
            Magnitude::of_le_bytes(denominator),
            at.add(TWOS).cast::<i64>().read(),
            at.add(FIVES).cast::<i64>().read(),
        )
    }
}

/// `Rational.fromInt`.
#[unsafe(no_mangle)]
pub extern "C" fn souther_rational_from_int(value: i64) -> *mut Rational {
    rational_of(&Ratio::of_int(value))
}

/// `Rational.fromDecimal`, and the reading of a `Decimal` an operator does as an exact number.
///
/// # Safety
///
/// `at` is a `Decimal` the runtime answered, and the scope it was made in is still open. So for every
/// function here that reads a `Rational`, of one.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn souther_rational_from_decimal(at: *const Decimal) -> *mut Rational {
    rational_of(&Ratio::of_decimal(&unsafe { amount(at) }))
}

/// The unary `-`.
///
/// # Safety
///
/// As [`souther_rational_from_decimal`].
#[unsafe(no_mangle)]
pub unsafe extern "C" fn souther_rational_negate(at: *const Rational) -> *mut Rational {
    rational_of(&unsafe { ratio(at) }.negated())
}

/// Whether a `Rational` is nought: what a division asks of its divisor before it divides.
///
/// # Safety
///
/// As [`souther_rational_from_decimal`].
#[unsafe(no_mangle)]
pub unsafe extern "C" fn souther_rational_is_zero(at: *const Rational) -> Bool {
    Bool::from(unsafe { ratio(at) }.is_zero())
}

/// Whether a `Rational` is a whole number.
///
/// # Safety
///
/// As [`souther_rational_from_decimal`].
#[unsafe(no_mangle)]
pub unsafe extern "C" fn souther_rational_is_whole(at: *const Rational) -> Bool {
    Bool::from(unsafe { ratio(at) }.is_whole())
}

/// Whether a `Rational` has a finite decimal spelling.
///
/// # Safety
///
/// As [`souther_rational_from_decimal`].
#[unsafe(no_mangle)]
pub unsafe extern "C" fn souther_rational_has_finite_decimal(at: *const Rational) -> Bool {
    Bool::from(unsafe { ratio(at) }.has_finite_decimal())
}

/// Two `Rational`s by exact value, whatever their exponents, written through `out`: `<`, `<=`, `>`,
/// `>=` and `Rational.compare`.
///
/// A pair that needs more room to be ordered than a run has, two values that close at exponents
/// that far from one another, answers [`Settled::NO_ROOM`]: a run with no room for what the answer
/// wanted, and not a value with no place.
///
/// # Safety
///
/// As [`souther_rational_from_decimal`], and `out` is room for a [`Comparison`].
#[unsafe(no_mangle)]
pub unsafe extern "C" fn souther_rational_compare(
    left: *const Rational,
    right: *const Rational,
    out: *mut Comparison,
) -> Settled {
    let ordering = unsafe { ratio(left).compare(&ratio(right)) };
    unsafe { written(ordering, |it| Comparison(it as i64), out) }
}

/// Whether two `Rational`s are one value: `==`, `!=`, and wherever a value holding one is compared.
///
/// Each value is kept in one form, so two are equal where what the arena holds of them is, and
/// nothing is ordered or built: this never runs out of room, as [`souther_rational_compare`] may.
///
/// # Safety
///
/// As [`souther_rational_from_decimal`].
#[unsafe(no_mangle)]
pub unsafe extern "C" fn souther_rational_equal(
    left: *const Rational,
    right: *const Rational,
) -> Bool {
    Bool::from(unsafe { kept(left) == kept(right) })
}

/// A `Rational`'s hash, from the one form each value is kept in, so two that are equal hash alike:
/// its sign, the bytes of its numerator and its denominator, and its powers of two and five, and
/// never written out as text first. Read where the arena holds them, which are the bytes the parts
/// are written as, and nothing is built.
///
/// # Safety
///
/// As [`souther_rational_from_decimal`].
#[unsafe(no_mangle)]
pub unsafe extern "C" fn souther_rational_hash(at: *const Rational) -> Hash {
    let held = unsafe { kept(at) };
    let slot = |at: usize| i64::from_le_bytes(held[at..at + 8].try_into().expect("a slot"));
    let signed = slot(SIGNED_NUMERATOR);
    let numerator_length = signed.unsigned_abs() as usize;
    hash_of_parts(&[
        &[u8::from(signed < 0)],
        &held[BYTES..BYTES + numerator_length],
        &held[BYTES + numerator_length..],
        &slot(TWOS).to_le_bytes(),
        &slot(FIVES).to_le_bytes(),
    ])
}

/// `+` and `Rational.add`, written through `out` where the sum is one a `Rational` holds.
///
/// # Safety
///
/// As [`souther_rational_from_decimal`], and `out` is room for the address of a `Rational`.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn souther_rational_add(
    left: *const Rational,
    right: *const Rational,
    out: *mut *mut Rational,
) -> Settled {
    let sum = unsafe { ratio(left).add(&ratio(right)) };
    unsafe { written(sum, |it| rational_of(&it), out) }
}

/// `-` and `Rational.subtract`, as [`souther_rational_add`].
///
/// # Safety
///
/// As [`souther_rational_add`].
#[unsafe(no_mangle)]
pub unsafe extern "C" fn souther_rational_subtract(
    left: *const Rational,
    right: *const Rational,
    out: *mut *mut Rational,
) -> Settled {
    let difference = unsafe { ratio(left).subtract(&ratio(right)) };
    unsafe { written(difference, |it| rational_of(&it), out) }
}

/// `*` and `Rational.multiply`, as [`souther_rational_add`].
///
/// # Safety
///
/// As [`souther_rational_add`].
#[unsafe(no_mangle)]
pub unsafe extern "C" fn souther_rational_multiply(
    left: *const Rational,
    right: *const Rational,
    out: *mut *mut Rational,
) -> Settled {
    let product = unsafe { ratio(left).multiply(&ratio(right)) };
    unsafe { written(product, |it| rational_of(&it), out) }
}

/// `/` and `Rational.divide`, as [`souther_rational_add`], over a divisor
/// [`souther_rational_is_zero`] has said is not nought.
///
/// # Safety
///
/// As [`souther_rational_add`].
#[unsafe(no_mangle)]
pub unsafe extern "C" fn souther_rational_divide(
    dividend: *const Rational,
    divisor: *const Rational,
    out: *mut *mut Rational,
) -> Settled {
    let quotient = unsafe { ratio(dividend).divide(&ratio(divisor)) };
    unsafe { written(quotient, |it| rational_of(&it), out) }
}

/// `Rational.toWholeNumber` of a value [`souther_rational_is_whole`] has said is whole, written
/// through `out` where it is an `Int`.
///
/// # Safety
///
/// As [`souther_rational_from_decimal`], and `out` is room for an `Int`.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn souther_rational_to_whole(at: *const Rational, out: *mut i64) -> Settled {
    unsafe { written(ratio(at).to_whole(), |it| it, out) }
}

/// `Rational.toFiniteDecimal` of a value [`souther_rational_has_finite_decimal`] has said has one,
/// written through `out` where a `Decimal` holds it.
///
/// # Safety
///
/// As [`souther_rational_from_decimal`], and `out` is room for the address of a `Decimal`.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn souther_rational_to_finite_decimal(
    at: *const Rational,
    out: *mut *mut Decimal,
) -> Settled {
    let decimal = unsafe { ratio(at) }.to_finite_decimal();
    unsafe { written(decimal, |it| decimal_of(&it), out) }
}

/// `Rational.toInt`, written through `out` where the whole number the value rounds to is an `Int`.
///
/// # Safety
///
/// As [`souther_rational_from_decimal`], `mode` is a value of `RoundingMode`, and `out` is room
/// for an `Int`.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn souther_rational_to_int(
    mode: *const Value,
    at: *const Rational,
    out: *mut i64,
) -> Settled {
    let whole = unsafe { ratio(at).to_int(rounding(mode)) };
    unsafe { written(whole, |it| it, out) }
}

/// `Rational.toDecimal`, written through `out` where the scale is one a `Decimal` has and the value
/// at it is one a `Decimal` holds.
///
/// # Safety
///
/// As [`souther_rational_to_int`], and `out` is room for the address of a `Decimal`.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn souther_rational_to_decimal(
    scale: i64,
    mode: *const Value,
    at: *const Rational,
    out: *mut *mut Decimal,
) -> Settled {
    let rounded = unsafe { ratio(at).to_decimal(scale, rounding(mode)) };
    unsafe { written(rounded, |it| decimal_of(&it), out) }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::amount::Amount;
    use crate::{souther_scope_close, souther_scope_open};

    fn ratio_of(n: i64, d: i64) -> Ratio {
        Ratio::of_int(n)
            .divide(&Ratio::of_int(d))
            .expect("a small quotient has a place")
    }

    #[test]
    fn what_the_arena_holds_reads_back_as_what_went_in() {
        let scope = souther_scope_open();
        for value in [
            Ratio::ZERO,
            ratio_of(1, 3),
            ratio_of(-7, 12),
            Ratio::of_int(i64::MIN),
            Ratio::of_decimal(&Amount::from_trusted_parts(true, &[9], i32::MIN)),
            Ratio::of_decimal(&Amount::from_trusted_parts(false, &[1], i32::MAX)),
        ] {
            let at = rational_of(&value);
            assert_eq!(unsafe { ratio(at) }, value);
        }
        let third = souther_rational_from_int(3);
        let one_third = {
            let mut out = std::ptr::null_mut();
            let one = souther_rational_from_int(1);
            assert_eq!(
                unsafe { souther_rational_divide(one, third, &mut out) },
                Settled::WROTE
            );
            out
        };
        let mut order = Comparison(0);
        assert_eq!(
            unsafe { souther_rational_compare(one_third, third, &mut order) },
            Settled::WROTE
        );
        assert_eq!(order, Comparison(-1));
        assert_eq!(unsafe { souther_rational_is_whole(one_third) }, Bool::FALSE);
        assert_eq!(unsafe { souther_rational_is_whole(third) }, Bool::TRUE);
        let mut whole = 0;
        assert_eq!(
            unsafe { souther_rational_to_whole(third, &mut whole) },
            Settled::WROTE
        );
        assert_eq!(whole, 3);
        souther_scope_close(scope);
    }

    /// A `Decimal` that becomes a `Rational` comes back as that `Decimal`, through the parts the two
    /// are read and written as.
    #[test]
    fn a_decimal_comes_back_as_itself() {
        for (negative, digits, scale) in [
            (false, 5u8, 1),
            (true, 25, 2),
            (false, 3, -3),
            (false, 1, i32::MAX),
        ] {
            let written = Amount::from_trusted_parts(negative, &[digits], scale);
            let back = Ratio::of_decimal(&written).to_finite_decimal().ok();
            assert_eq!(back, Some(written));
        }
    }

    /// The two limits are two, each answered as what it is and neither ending the process, and room
    /// is written only where the answer is.
    #[test]
    fn what_has_no_place_is_not_what_there_was_no_room_for() {
        let mut out = 7u8;
        assert_eq!(
            unsafe { written(Err::<u8, _>(Failure::NoPlace), |it| it, &mut out) },
            Settled::NO_PLACE
        );
        assert_eq!(
            unsafe { written(Err::<u8, _>(Failure::NoRoom), |it| it, &mut out) },
            Settled::NO_ROOM
        );
        assert_eq!(out, 7, "nothing is written where there is no answer");
        assert_eq!(
            unsafe { written(Ok::<u8, Failure>(3), |it| it + 1, &mut out) },
            Settled::WROTE
        );
        assert_eq!(out, 4);
    }

    /// Two values made apart are equal, and hash alike, where they are one value, and equal says so
    /// without ordering them.
    #[test]
    fn one_value_made_two_ways_is_equal_and_hashes_alike() {
        let scope = souther_scope_open();
        let half = rational_of(&ratio_of(1, 2));
        let two_quarters = rational_of(&ratio_of(2, 4));
        let a_third = rational_of(&ratio_of(1, 3));
        unsafe {
            assert_eq!(souther_rational_equal(half, two_quarters), Bool::TRUE);
            assert_eq!(souther_rational_equal(half, a_third), Bool::FALSE);
            assert_eq!(
                souther_rational_hash(half),
                souther_rational_hash(two_quarters)
            );
        }
        souther_scope_close(scope);
    }

    /// What is read of the arena is what the value's parts are written as: equality and the hash
    /// read the one, and agree with the value the other is built back into, below nought, at nought
    /// and over parts many bytes wide.
    #[test]
    fn what_the_arena_holds_is_the_value_compared_and_hashed() {
        let scope = souther_scope_open();
        let wide = ratio_of(1, 3)
            .multiply(&Ratio::of_int(i64::MAX))
            .and_then(|it| it.multiply(&Ratio::of_int(i64::MAX)))
            .expect("a product has a place");
        let values = [Ratio::ZERO, ratio_of(-7, 12), ratio_of(1, 3), wide];
        for (at, one) in values.iter().enumerate() {
            let kept_one = rational_of(one);
            let (negative, numerator, denominator, twos, fives) = one.parts();
            let built = numerator.with_le_bytes(|numerator| {
                denominator.with_le_bytes(|denominator| {
                    hash_of_parts(&[
                        &[u8::from(negative)],
                        numerator,
                        denominator,
                        &twos.to_le_bytes(),
                        &fives.to_le_bytes(),
                    ])
                })
            });
            assert_eq!(unsafe { souther_rational_hash(kept_one) }, built, "{one:?}");
            for (other_at, other) in values.iter().enumerate() {
                let equal = unsafe { souther_rational_equal(kept_one, rational_of(other)) };
                assert_eq!(
                    equal,
                    Bool::from(at == other_at),
                    "{one:?} against {other:?}"
                );
            }
        }
        souther_scope_close(scope);
    }
}
