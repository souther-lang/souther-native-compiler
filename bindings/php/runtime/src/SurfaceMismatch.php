<?php

declare(strict_types=1);

namespace Souther\Runtime;

/**
 * A library of the ABI generation this runtime calls, or the declarations it is declared by, of
 * another manifest than the binding loading it was generated from: the same names can be other
 * cases in another order, or other fields, which the binding would read by the wrong tokens and
 * layout. Refused where it is loaded, before any function of the model is called.
 */
final class SurfaceMismatch extends \RuntimeException
{
}
