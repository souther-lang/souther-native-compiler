// A value stands in this thread's arena and is not read from another thread, even through a
// shared reference: a value is `Copy`, so one shared is one another thread could keep.

include!("../library.rs");

fn main() {
    let runtime = runtime();
    runtime
        .run(|run| {
            let made = make(run);
            let shared = &made;
            std::thread::scope(|threads| {
                threads.spawn(move || {
                    shared.library();
                });
            });
        })
        .unwrap();
}
