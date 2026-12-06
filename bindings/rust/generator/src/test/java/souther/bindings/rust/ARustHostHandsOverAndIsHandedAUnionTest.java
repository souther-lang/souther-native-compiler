package souther.bindings.rust;

import org.junit.jupiter.api.Test;
import souther.bindings.testkit.HostSuite;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A union no declaration names is an enum to a Rust host, a variant for each member: a declared one
 * holding its handle, a primitive Rust's own value. A behavior answering one is told which case the
 * value is, and a case of a member sum comes back as that member; a host implementation answering
 * one hands the library the variant it chose, a primitive carried into the union.
 */
class ARustHostHandsOverAndIsHandedAUnionTest {

    private static final String SHOP = """
            module shop exposing ( Money, Free, Paid, Owed, Settled, charge, chargedFree,
                                   quantityOf, flaggedOf, labelOf, doubledQuantity, rated )

            data Money = Int
                invariant notNegative = value >= 0

            data Free
            data Paid = { amount: Money }
            data Waived = { reason: String }
            data Owed = { amount: Money, overdue: Bool }
            data Settled = Free | Paid | Waived

            behavior charge : (paid: Int) -> Owed | Settled
            let charge (paid) =
                if paid > 1 then Waived { reason = "goodwill" }
                else if paid > 0 then Free
                else Owed { amount = Money(1), overdue = true }

            behavior chooseCharge : (paid: Int) -> Owed | Settled

            behavior chargedFree : (paid: Int) -> Bool
                depends on chooseCharge
            let chargedFree (paid, chooseCharge) = match chooseCharge(paid) with
                | Free -> true
                | Paid -> false
                | Waived -> false
                | Owed -> false

            behavior quantityOf : (paid: Int) -> Int | Free
            let quantityOf (paid) = if paid > 0 then paid else Free

            behavior flaggedOf : (paid: Int) -> Bool | Free
            let flaggedOf (paid) = if paid > 0 then paid > 1 else Free

            behavior labelOf : (paid: Int) -> String | Free
            let labelOf (paid) = if paid > 0 then "paid" else Free

            behavior chooseQuantity : (paid: Int) -> Int | Free

            behavior doubledQuantity : (paid: Int) -> Int
                depends on chooseQuantity
            let doubledQuantity (paid, chooseQuantity) = match chooseQuantity(paid) with
                | Int as n -> n * 2
                | Free -> -1

            behavior rated : (amount: Decimal) -> Decimal | Free
            let rated (amount) = if amount == 0m then Free else amount
            """;

    private static final String HOST = """
            use unions::shop::behavior::{
                self, charge, chooseCharge, chooseQuantity, flaggedOf, labelOf, quantityOf, rated,
            };
            use unions::shop::data::declared::{Free, Money, Owed, Settled};
            use unions::{Decimal, HostError, Library, Run};

            struct FreeFromTwo;

            impl chooseCharge::Behavior for FreeFromTwo {
                fn apply<'run>(&self, run: &mut Run<'run>, paid: i64) -> Result<chooseCharge::Result<'run>, HostError> {
                    Ok(if paid >= 2 {
                        chooseCharge::Result::Settled(Free::new(run)?.into_result().map_err(|it| it.code().to_owned())?.into())
                    } else {
                        let amount = Money::new(run, 1)?.into_result().map_err(|it| it.code().to_owned())?;
                        chooseCharge::Result::Owed(Owed::new(run, amount, true)?.into_result().map_err(|it| it.code().to_owned())?)
                    })
                }
            }

            struct Halved;

            impl chooseQuantity::Behavior for Halved {
                fn apply<'run>(&self, _run: &mut Run<'run>, paid: i64) -> Result<chooseQuantity::Result<'run>, HostError> {
                    Ok(if paid > 0 { chooseQuantity::Result::Int(paid / 2) } else { chooseQuantity::Result::Free(free()?) })
                }
            }

            fn free<'run>() -> Result<unions::shop::Free<'run>, HostError> {
                Err("no run to make one in".into())
            }

            fn said(charge: charge::Result<'_>) -> String {
                match charge {
                    charge::Result::Owed(owed) => format!("owed {}", owed.amount().value()),
                    charge::Result::Settled(settled) => match Settled::which(&settled) {
                        Settled::Case::Free(_) => "free".to_owned(),
                        Settled::Case::Paid(paid) => format!("paid {}", paid.amount().value()),
                        Settled::Case::_Kept(_) => "a case the model keeps".to_owned(),
                    },
                }
            }

            fn main() {
                let path = std::env::args().nth(1).expect("the library's path");
                // SAFETY: the library the binding was generated from.
                let library = unsafe { Library::load(&path) }.expect("the library loads");
                let chooser = chooseCharge::implement(&library, FreeFromTwo);
                let halved = chooseQuantity::implement(&library, Halved);
                library
                    .run(|run| {
                        for paid in [0, 1, 2] {
                            println!("charge {paid}: {}", said(charge::call(run, paid).unwrap()));
                        }
                        for paid in [0, 3] {
                            let quantity = match quantityOf::call(run, paid).unwrap() {
                                quantityOf::Result::Int(n) => format!("{n}"),
                                quantityOf::Result::Free(_) => "free".to_owned(),
                            };
                            let flagged = match flaggedOf::call(run, paid).unwrap() {
                                flaggedOf::Result::Bool(b) => format!("{b}"),
                                flaggedOf::Result::Free(_) => "free".to_owned(),
                            };
                            let label = match labelOf::call(run, paid).unwrap() {
                                labelOf::Result::String(s) => s,
                                labelOf::Result::Free(_) => "free".to_owned(),
                            };
                            println!("{paid}: {quantity} {flagged} {label}");
                        }
                        for amount in [Decimal::of(0, 0), Decimal::of(125, 2)] {
                            match rated::call(run, &amount).unwrap() {
                                rated::Result::Decimal(d) => println!("rated: {}e-{}", d.unscaled(), d.scale()),
                                rated::Result::Free(_) => println!("rated: free"),
                            }
                        }
                        let charged = behavior::chargedFree::bind(&library, &chooser);
                        println!("charged free: {} {}", charged.call(run, 1).unwrap(), charged.call(run, 2).unwrap());
                        let doubled = behavior::doubledQuantity::bind(&library, &halved);
                        println!("doubled: {}", doubled.call(run, 9).unwrap());
                        println!("doubled free: {}", doubled.call(run, 0).unwrap_err());
                    })
                    .unwrap();
            }
            """;

    private static final HostSuite.Scenario SCENARIO =
            RustHost.HOSTS.scenario(HOST, "unions", SHOP);

    @Test
    void aUnionIsAnEnumOfItsMembers() throws Exception {
        String said = HostSuite.ran(SCENARIO);

        assertThat(said).isEqualTo("""
                charge 0: owed 1
                charge 1: free
                charge 2: a case the model keeps
                0: free free free
                3: 3 true paid
                rated: free
                rated: 125e-2
                charged free: false true
                doubled: 8
                doubled free: a host implementation failed: no run to make one in
                """);
    }
}
