package souther.bindings.go;

import org.junit.jupiter.api.Test;
import souther.bindings.testkit.HostSuite;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A union no declaration names is an interface the library hands over as the type of the member
 * the case it says is belongs to, a declared member holding its handle and a primitive one Go's
 * own value, and a member sum's cases are told apart by the sum's own.
 */
class AGoHostIsHandedAUnionTest {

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
            package main

            import (
            	"errors"
            	"fmt"
            	"os"

            	"example.com/unions"
            	"example.com/unions/shop"
            	"example.com/unions/shop/behavior/charge"
            	"example.com/unions/shop/behavior/chargedFree"
            	"example.com/unions/shop/behavior/chooseCharge"
            	"example.com/unions/shop/behavior/chooseQuantity"
            	"example.com/unions/shop/behavior/doubledQuantity"
            	"example.com/unions/shop/behavior/flaggedOf"
            	"example.com/unions/shop/behavior/labelOf"
            	"example.com/unions/shop/behavior/quantityOf"
            	"example.com/unions/shop/behavior/rated"
            	"example.com/unions/shop/data/declared/Free"
            	"example.com/unions/shop/data/declared/Money"
            	"example.com/unions/shop/data/declared/Owed"
            	"example.com/unions/shop/data/declared/Settled"

            	"github.com/raoh-project/raoh-go"
            )

            func made[T any](value T, err error) T {
            	if err != nil {
            		panic(err)
            	}
            	return value
            }

            // freeFromTwo chooses a charge as a host would: free from two paid, owed before.
            type freeFromTwo struct{}

            func (freeFromTwo) Apply(r *unions.Run, paid int64) (chooseCharge.Result, error) {
            	if paid >= 2 {
            		free, err := Free.New(r)
            		if err != nil {
            			return nil, err
            		}
            		return Settled.FromFree(free), nil
            	}
            	amount, err := Money.New(r, 1)
            	if err != nil {
            		return nil, err
            	}
            	owed, err := Owed.New(r, amount, true)
            	if err != nil {
            		return nil, err
            	}
            	return owed, nil
            }

            // halved chooses a quantity, and has nothing to say where there is none.
            type halved struct{}

            func (halved) Apply(r *unions.Run, paid int64) (chooseQuantity.Result, error) {
            	if paid > 0 {
            		return chooseQuantity.ResultInt{Value: paid / 2}, nil
            	}
            	return nil, errors.New("no run to make one in")
            }

            func said(charged charge.Result) string {
            	switch it := charged.(type) {
            	case shop.Owed:
            		return fmt.Sprintf("owed %d", it.Amount().Value())
            	case shop.Settled:
            		switch settled := Settled.Which(it).(type) {
            		case shop.Free:
            			return "free"
            		case shop.Paid:
            			return fmt.Sprintf("paid %d", settled.Amount().Value())
            		case Settled.CaseKept:
            			return "a case the model keeps"
            		}
            	}
            	panic("a case the model does not have")
            }

            func main() {
            	library, err := unions.Load(os.Args[1])
            	if err != nil {
            		panic(err)
            	}
            	err = library.Run(func(r *unions.Run) error {
            		for _, paid := range []int64{0, 1, 2} {
            			fmt.Printf("charge %d: %s\\n", paid, said(made(charge.Call(r, paid))))
            		}
            		for _, paid := range []int64{0, 3} {
            			quantity := "free"
            			if it, ok := made(quantityOf.Call(r, paid)).(quantityOf.ResultInt); ok {
            				quantity = fmt.Sprint(it.Value)
            			}
            			flagged := "free"
            			if it, ok := made(flaggedOf.Call(r, paid)).(flaggedOf.ResultBool); ok {
            				flagged = fmt.Sprint(it.Value)
            			}
            			label := "free"
            			if it, ok := made(labelOf.Call(r, paid)).(labelOf.ResultString); ok {
            				label = it.Value
            			}
            			fmt.Printf("%d: %s %s %s\\n", paid, quantity, flagged, label)
            		}
            		for _, amount := range []string{"0", "1.25"} {
            			switch it := made(rated.Call(r, raoh.MustDecimal(amount))).(type) {
            			case rated.ResultDecimal:
            				fmt.Printf("rated: %se-%d\\n", it.Value.Unscaled(), it.Value.Scale())
            			case shop.Free:
            				fmt.Printf("rated: free\\n")
            			}
            		}
            		charged := chargedFree.Bind(r, chooseCharge.Implement(r, freeFromTwo{}))
            		fmt.Printf("charged free: %v %v\\n", made(charged.Call(r, 1)), made(charged.Call(r, 2)))
            		doubled := doubledQuantity.Bind(r, chooseQuantity.Implement(r, halved{}))
            		fmt.Printf("doubled: %d\\n", made(doubled.Call(r, 9)))
            		_, err := doubled.Call(r, 0)
            		fmt.Printf("doubled free: %v\\n", err)
            		return nil
            	})
            	if err != nil {
            		panic(err)
            	}
            }
            """;

    private static final HostSuite.Scenario SCENARIO =
            GoHost.HOSTS.scenario(HOST, "example.com/unions", SHOP);

    @Test
    void aUnionIsAnInterfaceOverTheTypesOfItsMembers() throws Exception {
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
