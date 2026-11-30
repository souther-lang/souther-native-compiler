<?php

declare(strict_types=1);

namespace Souther\Runtime;

/**
 * A call the library had no room to answer: the working width an exact answer is worked out at was
 * past what the library keeps one in. Ordering two `Rational`s that close, at exponents that far
 * apart, is one.
 *
 * Not a `SoutherAbort`. The language owes an answer here and gives no reason for there being none;
 * the library ran out of room to work it out. The call that threw this is over and nothing else is:
 * the run it was made in is still going, the values made in it are still good, and the next call is
 * made as any other.
 */
final class RunNoRoom extends \RuntimeException implements SoutherFailure
{
    public function __construct(int $number)
    {
        parent::__construct('the library had no room for the working width the answer is worked'
            . ' out at', $number);
    }
}
