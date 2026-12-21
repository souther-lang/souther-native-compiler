<?php

declare(strict_types=1);

namespace Souther\Runtime;

/**
 * A map handed to the library, or returned to it by an implementation, under two keys the model's
 * equality holds one, which no map of the model is.
 *
 * Not a `SoutherAbort`: no computation of the model came to it, and nothing was run over the value.
 * Not the implementation's own exception either, where an implementation returned it: one an
 * implementation throws itself comes back as an `ImplementationFailed`. The call that
 * threw this is over and nothing else is: the run it was made in is still going, and the values
 * made in it are still good. Two keys a PHP array had already made one before it was handed over
 * are not seen.
 */
final class DuplicateKey extends \RuntimeException implements SoutherFailure
{
    public function __construct(int $number)
    {
        parent::__construct('a map handed over holds two keys the model holds equal', $number);
    }
}
