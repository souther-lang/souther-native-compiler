# php-cart

The PHP counterpart of
[`boundaries-not-layers/examples/raoh-souther`](https://github.com/kawasima/boundaries-not-layers/tree/main/examples/raoh-souther).
The domain is `examples/cart-model`, the model every host's cart runs, compiled by this repository
into a shared library and its PHP binding. What is written in PHP is the boundaries around it: HTTP JSON decoded with
[raoh-php](https://github.com/kawasima/raoh-php) into the model's values, and the behaviors the
model asks a host for implemented over PDO and SQLite.

## What is in it

The rules of the cart are in `examples/cart-model/cart.sou` and nowhere else: the capacity of 10000, which a
`PendingItem` holds or is not built; the 10% discount at 5000 and above; that an empty cart is not
ordered and a quotation is for a corporation. Its `example` rows state what each behavior answers,
and they run when it is built, so a rule that stopped holding stops the build.

The PHP is two directories, one for each boundary. `src/Http` decodes a request into a behavior's
arguments, calls the behavior as it would call any PHP function, and picks the response with a
`match` on the class of what it answered:

    [$userId, $orderer] = Decoders::checkout()
        ->decode($request->body)
        ->orElseThrow(BadRequest::of(...));

    $answer = ($this->placeOrder)(Declared\OrderId::new(Uuid::v4())->getOrThrow(), $userId, $orderer);

    return match ($answer::class) {
        OrderPlaced::class => Response::created(Declared\Order::encode($answer->order())),
        EmptyCart::class => Response::unprocessable('empty_cart'),
        SaleEnded::class => Response::unprocessable('sale_ended'),
        ProductNotFound::class => Response::unprocessable('product_not_found'),
    };

`src/Database` holds the five behaviors the model leaves to a host (`loadProduct`, `loadCart`,
`saveItem`, `priceCart`, `saveOrder`), each a class extending the one the binding generates for it (`Behavior\LoadCart\Behavior`).
`src/CartApplication.php` binds the three composed behaviors (`addItemToCart`, `placeOrder`,
`issueQuote`) to those once, routes the requests, and answers a request that does not decode with a
400.

A request is decoded by the decoders the binding generates for the model's types,
`Declared\UserId::decoder()` where the Java example calls `UserId.decoder()`, and those decoders are the
model's: they know which fields a type has, every rule the type states, a positive quantity, a name
that is not blank and a corporate number of thirteen digits among them, and which case an orderer
is. None of that is written again in PHP. raoh-php does the boundary's part in front of them: the
canonical form of what a client sends (an id and an email in lower case, an email and a name
without the spaces around them), and the forms the model leaves to a boundary (an id is a UUID, an
email is shaped like one). Trimming is not a rule the model could state instead, since an invariant
decides whether a value holds and never rewrites it.

Each of the boundary's steps is a raoh-php decoder, which writes the value in its form and refuses
what cannot be written so, as one step. An id's decoder is piped into the model's, since both are
about one value. An orderer's members are decoded each on their own, and the model reads the whole
whichever of them was refused (`Members`): of a refused member it is handed nothing, never the text
the boundary refused. So an email the boundary refuses does not keep the model from saying that a
company name is missing, and a request answers all of its issues at once.

Each handler answers an `Outcome`: the response, and whether what the request wrote is kept. That the
model answered is not that its answer is to be kept. `loadCart` makes a new user's cart row before the
capacity is decided, and a command the model then refuses rolls it back; only the answer a command
succeeds with commits.

There is no entity, no DTO, no repository and no view model. The classes of the model's types are
the binding's, and what a request is decoded into is a value of one of them. What an order or a
quotation is written back as is the model's own encoding of it, `Declared\Order::encode($order)`, so there is no second
description of an order to keep in step with the first. A `match` over an answer lists the cases
the model says it can answer, and the binding types the answer as a union of exactly those classes.

The one route the model plays no part in is the listing of a cart, `GET /carts/items`. The model has
no behavior for a screen's listing and needs none, so the handler reads the rows and writes them out
as they are.

## Building and running it

What it needs is `souther` with the native backend installed beside it, Composer, and PHP 8.2 or
later with the `ffi` and `pdo_sqlite` extensions. In a clone of this repository,
`SOUTHER=../../scripts/souther bin/build` builds the backend from the clone, which needs Maven and
Cargo, and runs it in place of an installed one.

    bin/build
    composer install
    vendor/bin/phpunit

`bin/build` runs the command line:

    souther compile --target native --library <here>/build/native \
        --binding php <here>/build/php --binding-option namespace=Model <here>/../cart-model

It writes the library into `build/native` and its binding into `build/php`, under the namespace
`Model`, which `composer.json` maps as it maps the application's own classes. The module is
`com.example.cart.domain`, so the classes of its types are `Model\Com\Example\Cart\Domain\*`, what
makes, reads and writes a value of one is `Model\Com\Example\Cart\Domain\Data\Declared\*`, which
the PHP here imports as `Declared`, and its behaviors are
`Model\Com\Example\Cart\Domain\Behavior\*`. The runtime the
binding calls is the package `souther-lang/php-runtime`, which `composer.json` requires and Composer
installs from Packagist.

The rows of the five injected behaviors state what an implementation should answer and are owed by
one; nothing in the model can answer them.

To serve it:

    php -d ffi.enable=1 -S localhost:8080 -t public public/index.php

The database is `build/cart.sqlite` unless `CART_DATABASE` names another file. It is seeded with the
user `11111111-1111-1111-1111-111111111111`, a product on sale at 1200
(`33333333-3333-3333-3333-333333333333`) and one no longer on sale
(`44444444-4444-4444-4444-444444444444`).

    curl -X POST localhost:8080/carts/items \
        -d '{"userId":"11111111-1111-1111-1111-111111111111","productId":"33333333-3333-3333-3333-333333333333","quantity":5}'
    curl -X POST localhost:8080/carts/checkout \
        -d '{"userId":"11111111-1111-1111-1111-111111111111","orderer":{"type":"Individual","email":"taro@example.com","name":"Taro"}}'

The second answers the order as the model writes it:

    {"id":"…","userId":"11111111-…","orderer":{"type":"Individual","email":"taro@example.com","name":"Taro"},
     "lines":[{"productId":"33333333-…","quantity":5,"unitPrice":1200}],
     "charge":{"subtotal":6000,"discount":600,"total":5400}}

The routes are the Java example's: `POST /carts/items`, `POST /carts/checkout`, `POST /carts/quote`
and `GET /carts/items?userId=...`. A body that does not decode is a 400 with raoh-php's issues, each
with its path. A business case the model answers (`CartFull`, `SaleEnded`, `EmptyCart`,
`ProductNotFound`) is a 422.

## What differs from the Java example

Most of what differs follows from where a value of the model lives. On the JVM it is an object like
any other. Here it is held in the library's arena for the length of one run, `Binding::run`, and a
value used after its run has ended throws `Expired`. A value leaves a run only as its external form.

So each request is one run, which `CartApplication::handle` opens around the route together with
the transaction. Everything that makes or reads a value of the model happens inside: decoding the
body, calling the behavior, and encoding the answer, which is JSON text by the time the run ends.
Nothing in the handlers says which run: every function of the binding is called in the innermost
one going. Nothing the application keeps across requests, the bound behaviors and the PDO
implementations, holds a value of the model.

The Java example writes its responses by hand, from each value's accessors into a map. Here the
responses are the model's encoding, so an order's amounts are under `charge` and a line carries no
subtotal of its own. An orderer's `type` is the name of its case, `Individual` or `Corporation`, in
the request as in the response, where the Java example spells it in lower case. The Java example
also reads the cart's listing into `CartItem` values through a repository; here it is rows, for the
reason above.

The model differs from the Java example's `cart.sou` in the discount, which it says as an integer
quotient, and in stating what an orderer's fields are, which the Java example leaves to raoh at its
boundary. `examples/cart-model/README.md` says both.

The answers keep the unnamed unions the model writes, such as `Product | ProductNotFound`. The PHP
binding types them as a union of case classes, so there is no `LoadProductResult` as there is in Java,
and an implementation answers `Declared\ProductNotFound::new()` rather than calling a factory on its
base class. A `match` over an answer's class is not checked for the cases it leaves out until it runs,
where it throws `UnhandledMatchError`; the Java `switch` over a sealed type is checked when it is
compiled.

On the way in, the Java example tells an orderer's case apart with raoh's `discriminate` and a
decoder for each case. Here raoh-php writes the members whose canonical form is the boundary's (the
email and the names), and the orderer as a whole goes to `Declared\Orderer::decoder()`, which reads its
`type`, the fields that case has and what each of them states, as the model's encoding of an orderer
says. An id's generated decoder is chained with raoh-php's `pipe`, where the Java one is reached with
`flatMap`. The database implementations
read a row back through the same decoder, handed the row as an array keyed by the type's field
names, as the Java ones hand the generated `decoder()` a map.

The rest is the platform. SQLite in place of H2, with UUIDs as text. PDO in place of jOOQ, and a
small `Transaction` in place of Spring's `TransactionTemplate`. Each test in
`tests/CartIntegrationTest.php` starts from a database of its own, where the Java tests share one.
