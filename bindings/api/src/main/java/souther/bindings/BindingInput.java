package souther.bindings;

/**
 * What a generator is given of a library: what the host's language surface is derived from, and
 * what is carried over as the driver wrote it.
 *
 * @param manifest     the library's model, from which a binding's surface is derived, and nothing
 *                     else of the program is reachable; every value that crosses in it is already
 *                     paired with the shape it crosses in ({@link ValueCrossing})
 * @param declarations the ABI the driver settled, carried over and not read
 * @param fingerprint  which manifest and declarations the library was linked beside, worked out
 *                     from the same bytes {@code manifest} was read from and {@code declarations}
 *                     copies; the binding is written to refuse a library that answers another
 */
public record BindingInput(Manifest manifest, Declarations declarations,
                           SurfaceFingerprint fingerprint) {
}
