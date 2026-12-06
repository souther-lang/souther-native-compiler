<?php

declare(strict_types=1);

namespace Souther\Runtime;

/**
 * A value of a type a Souther library declares, held where the library made it.
 */
interface NativeValue
{
    /**
     * @internal What a generated binding hands the library for this value. The name begins with
     * `_`, which no name of a model's does, so every other method of a class of a value is a field
     * the model declares.
     */
    public function _nativeHandle(): NativeHandle;
}
