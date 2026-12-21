package souther.bindings.rust;

import org.jspecify.annotations.Nullable;
import souther.bindings.NotBindable;

/**
 * A type this generator names itself and writes for a type of the model that has no declaration: a
 * union's, a function type's. Asking how a value crosses says what the type would be and writes
 * nothing, since what asks may turn out to be nothing a host can reach. It is written, and its
 * names claimed, the first time something the binding writes holds a value of it: so a name
 * another already has refuses the binding exactly where a host would have lost what holds it, and
 * a type nothing written holds takes no name.
 */
final class Written {

    private @Nullable Runnable writing;

    /** @param writing what writes the type and claims its names, refusing where one is taken */
    Written(Runnable writing) {
        this.writing = writing;
    }

    /**
     * Writes the type where it is not written yet.
     *
     * @throws NotBindable where the type cannot be named
     */
    void now() {
        Runnable it = writing;
        writing = null;
        if (it != null) {
            it.run();
        }
    }
}
