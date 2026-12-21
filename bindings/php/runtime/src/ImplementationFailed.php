<?php
declare(strict_types=1);

namespace Souther\Runtime;

/**
 * An implementation the library called that threw one of this runtime's failures as its own: a
 * failure of a call it made into the library, which it let go on out of it. The failure is
 * `getPrevious()`.
 *
 * An implementation's own exception of any other class comes back out of the call as itself. One
 * of this runtime's does not, so that a `SoutherFailure` a call throws is always what the library
 * said of that call: a `DuplicateKey` caught where a call returns is a map that call handed over,
 * and never one an implementation it reached handed to another call.
 */
final class ImplementationFailed extends \RuntimeException implements SoutherFailure
{
    public function __construct(SoutherFailure $failure)
    {
        parent::__construct('an implementation failed with a failure of a call it made: '
            . $failure->getMessage(), 0, $failure);
    }

    /**
     * `$implementation`, called as it is, with what it throws of this runtime's failures thrown as
     * one of this instead. What calls it hands it its arguments made already, and asks of what it
     * answers after it returns, so what this sees is the implementation's own doing and nothing a
     * crossing did.
     *
     * @internal
     */
    public static function guarding(\Closure $implementation): \Closure
    {
        return static function (mixed ...$arguments) use ($implementation): mixed {
            try {
                return $implementation(...$arguments);
            } catch (SoutherFailure $failure) {
                throw new self($failure);
            }
        };
    }
}
