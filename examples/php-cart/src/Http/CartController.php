<?php

declare(strict_types=1);

namespace App\Http;

use App\Database\Uuid;
use Model\Com\Example\Cart\Domain\Behavior\AddItemToCart;
use Model\Com\Example\Cart\Domain\Behavior\IssueQuote;
use Model\Com\Example\Cart\Domain\Behavior\PlaceOrder;
use Model\Com\Example\Cart\Domain\CartFull;
use Model\Com\Example\Cart\Domain\Corporation;
use Model\Com\Example\Cart\Domain\Data\Declared;
use Model\Com\Example\Cart\Domain\EmptyCart;
use Model\Com\Example\Cart\Domain\ItemAdded;
use Model\Com\Example\Cart\Domain\OrderPlaced;
use Model\Com\Example\Cart\Domain\ProductNotFound;
use Model\Com\Example\Cart\Domain\Quotation;
use Model\Com\Example\Cart\Domain\SaleEnded;
use PDO;
use Souther\Runtime\Date;

/**
 * The HTTP boundary. A body is decoded into the arguments of a behavior, the behavior is called
 * like any PHP function, and a `match` on the class of what it answered picks the response. What an
 * order or a quotation is written as is the model's own encoding of it.
 *
 * Every handler answers an `Outcome`, which says with the response whether what the request wrote
 * is kept: a command the model answered with success commits, and one it refused rolls back. A body
 * that does not decode throws `BadRequest`, which rolls the transaction back and which the
 * application answers with a 400.
 */
final readonly class CartController
{
    public function __construct(
        private AddItemToCart\Bound $addItemToCart,
        private PlaceOrder\Bound $placeOrder,
        private IssueQuote\Bound $issueQuote,
        private PDO $pdo,
    ) {
    }

    /** `POST /carts/items` */
    public function addItem(Request $request): Outcome
    {
        [$userId, $productId, $quantity] = Decoders::addItem()
            ->decode($request->body)
            ->orElseThrow(BadRequest::of(...));

        $answer = ($this->addItemToCart)($userId, $productId, $quantity);

        return match ($answer::class) {
            ItemAdded::class => Outcome::commit(Response::created()),
            ProductNotFound::class => Outcome::rollback(Response::unprocessable('product_not_found')),
            SaleEnded::class => Outcome::rollback(Response::unprocessable('sale_ended')),
            CartFull::class => Outcome::rollback(Response::unprocessable('cart_full')),
        };
    }

    /** `POST /carts/checkout` */
    public function checkout(Request $request): Outcome
    {
        [$userId, $orderer] = Decoders::checkout()
            ->decode($request->body)
            ->orElseThrow(BadRequest::of(...));

        $answer = ($this->placeOrder)(Declared\OrderId::new(Uuid::v4())->getOrThrow(), $userId, $orderer);

        return match ($answer::class) {
            OrderPlaced::class => Outcome::commit(Response::created(Declared\Order::encode($answer->order()))),
            EmptyCart::class => Outcome::rollback(Response::unprocessable('empty_cart')),
            SaleEnded::class => Outcome::rollback(Response::unprocessable('sale_ended')),
            ProductNotFound::class => Outcome::rollback(Response::unprocessable('product_not_found')),
        };
    }

    /** `POST /carts/quote`, for a corporation only. */
    public function quote(Request $request): Outcome
    {
        [$userId, $orderer] = Decoders::checkout()
            ->decode($request->body)
            ->orElseThrow(BadRequest::of(...));

        // issueQuote takes a Corporation, so the orderer is narrowed here.
        if (!$orderer instanceof Corporation) {
            return Outcome::rollback(Response::unprocessable('quote_for_corporations_only'));
        }
        // What day it is is the host's to say; how long a quotation holds is the model's.
        $today = Date::of(new \DateTimeImmutable('today'));

        $answer = ($this->issueQuote)(Declared\QuoteId::new(Uuid::v4())->getOrThrow(), $userId, $orderer, $today);

        return match ($answer::class) {
            Quotation::class => Outcome::commit(Response::ok(Declared\Quotation::encode($answer))),
            EmptyCart::class => Outcome::rollback(Response::unprocessable('empty_cart')),
            SaleEnded::class => Outcome::rollback(Response::unprocessable('sale_ended')),
            ProductNotFound::class => Outcome::rollback(Response::unprocessable('product_not_found')),
        };
    }

    /**
     * `GET /carts/items?userId=…&page=…&size=…`
     *
     * A listing for a screen, which the model has no behavior for and needs none: the rows are read
     * and written out as they are. Only the user is the model's, checked as every other input is.
     */
    public function listItems(Request $request): Outcome
    {
        $userId = Decoders::userId()
            ->decode($request->query['userId'] ?? null)
            ->orElseThrow(BadRequest::of(...));
        $page = max(0, (int) ($request->query['page'] ?? 0));
        $size = max(1, (int) ($request->query['size'] ?? 20));

        $count = $this->pdo->prepare(<<<'SQL'
            SELECT COUNT(*) FROM cart_item ci JOIN cart c ON c.cart_id = ci.cart_id WHERE c.user_id = ?
            SQL);
        $count->execute([$userId->value()]);
        $items = $this->pdo->prepare(<<<'SQL'
            SELECT ci.product_id AS productId, ci.quantity
            FROM cart_item ci JOIN cart c ON c.cart_id = ci.cart_id
            WHERE c.user_id = ?
            ORDER BY ci.product_id
            LIMIT ? OFFSET ?
            SQL);
        $items->execute([$userId->value(), $size, $page * $size]);

        // A listing writes nothing, so there is nothing to keep.
        return Outcome::rollback(Response::ok(Response::json([
            'total' => (int) $count->fetchColumn(),
            'page' => $page,
            'size' => $size,
            'items' => $items->fetchAll(PDO::FETCH_ASSOC),
        ])));
    }
}
