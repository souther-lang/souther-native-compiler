// A run is this thread's arena and is not read from another thread, even through a shared
// reference.

include!("../library.rs");

fn main() {
    let runtime = runtime();
    runtime
        .run(|run| {
            let shared = &*run;
            std::thread::scope(|threads| {
                threads.spawn(move || {
                    shared.library();
                });
            });
        })
        .unwrap();
}
