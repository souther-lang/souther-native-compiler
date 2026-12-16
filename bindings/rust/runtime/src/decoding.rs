//! A type's reading of a host's value, and a constructor, as raoh decoders a host composes with its
//! own, as a JVM host composes a type's `decoder()`: the issues of both come back together.
//!
//! A raoh decoder is `Fn` and answers issues or a value, and nothing else. The model's steps read in
//! a run, which is `&mut`, and may end it for a reason of their own, which is no issue of the
//! input. So a run is lent to the decoders of one decode through a [`Decoding`], which holds the
//! run and the first failure a step answered: the step answers no issue then, which stops its
//! field and no other, and the failure is what the decode comes to once it is done.

use std::cell::RefCell;

use raoh::json::{Json, View};
use raoh::{Decoder, Issues, decoder_fn};

use crate::native::{Construction, Reading};
use crate::{Failure, Loaded, Run};

/// A run lent to the raoh decoders of one decode, and the first failure one of the model's steps
/// answered in it.
pub struct Decoding<'d, 'run, L> {
    run: RefCell<&'d mut Run<'run, L>>,
    failed: RefCell<Option<Failure>>,
}

impl<'d, 'run, L: Loaded> Decoding<'d, 'run, L> {
    /// What `decode` comes to, with the decoders it makes reading in `run`: the value, or the
    /// issues found, unless one of the model's steps ended the run, which is the `Err` outside.
    ///
    /// # Errors
    ///
    /// The first failure a step of the model's answered.
    pub fn read<T>(
        run: &'d mut Run<'run, L>,
        decode: impl FnOnce(&Self) -> Result<T, Issues>,
    ) -> Result<Result<T, Issues>, Failure> {
        let decoding = Decoding {
            run: RefCell::new(run),
            failed: RefCell::new(None),
        };
        let read = decode(&decoding);
        match decoding.failed.into_inner() {
            Some(failure) => Err(failure),
            None => Ok(read),
        }
    }

    /// `make`, which makes a value of the model of its input or answers what it refused it for,
    /// as a raoh decoder: a constructor, or a type's reading. What it refuses is an issue at the
    /// path the decoder is reached at.
    pub fn of<'a, I: ?Sized, T, A: Answered<T>>(
        &'a self,
        make: impl Fn(&mut Run<'run, L>, &I) -> Result<A, Failure> + 'a,
    ) -> impl Decoder<I, Output = T> + 'a {
        decoder_fn(move |input: &I, path| {
            let answered = make(&mut self.run.borrow_mut(), input);
            match answered.map(Answered::into_result) {
                Ok(Ok(value)) => Ok(value),
                Ok(Err(issues)) => Err(issues.rebase(path)),
                Err(failure) => {
                    self.failed.borrow_mut().get_or_insert(failure);
                    Err(Issues::new())
                }
            }
        })
    }

    /// `decode_host`, a type's reading of a value of a host's own, as a raoh decoder of what a host
    /// decoded: the value is handed to the library as raoh views it (the host value form), a
    /// member that is not there as one and a number as its lexeme, and whether the type takes it,
    /// and what is wrong where it does not, is the library's to say, as it says it of text.
    pub fn reading<'a, T>(
        &'a self,
        decode_host: impl Fn(&mut Run<'run, L>, &[u8]) -> Result<Reading<T>, Failure> + 'a,
    ) -> impl Decoder<Json, Output = T> + 'a {
        self.of(move |run, input: &Json| decode_host(run, &host_value(input)))
    }
}

/// What a constructor or a type's reading answers: a value, or what it was refused for.
pub trait Answered<T> {
    /// The value, or the issues it was refused for.
    ///
    /// # Errors
    ///
    /// What the value was refused for.
    fn into_result(self) -> Result<T, Issues>;
}

impl<T> Answered<T> for Construction<T> {
    fn into_result(self) -> Result<T, Issues> {
        Construction::into_result(self).map_err(Issues::from)
    }
}

impl<T> Answered<T> for Reading<T> {
    fn into_result(self) -> Result<T, Issues> {
        Reading::into_result(self)
    }
}

/// The tags of the host value form, in which a value of a host's own is handed to a type's reading:
/// what raoh viewed of each place, and nothing decided from it. The numbers are the ABI
/// generation's (`HOST_VALUE_*`), which a test holds these to.
mod tag {
    pub const MISSING: u8 = 0;
    pub const NULL: u8 = 1;
    pub const FALSE: u8 = 2;
    pub const TRUE: u8 = 3;
    pub const STRING: u8 = 4;
    pub const NUMBER: u8 = 5;
    pub const ARRAY: u8 = 7;
    pub const OBJECT: u8 = 8;
    pub const DEEPER: u8 = 11;
    /// How many containers the form nests at most, as many as text may.
    pub const DEEPEST: usize = 200;
}

/// `input` as raoh views it, written in the host value form: each place the view raoh gives of it,
/// a number as its lexeme, so `1.50` reaches the library as `1.50` and not as the float nearest
/// it, and an object's members in the order raoh hands them. A value nesting deeper than the form
/// does is written as going on deeper where it passes that depth, which the reading comes to as it
/// comes to text that nests deeper.
fn host_value(input: &Json) -> Vec<u8> {
    let mut out = Vec::new();
    written(input, &mut out, 0);
    out
}

/// `input`, which `depth` containers hold, onto `out`. It calls itself once for each container it
/// enters, and enters none past [`tag::DEEPEST`]: raoh hands an object's members only to a visitor.
fn written(input: &Json, out: &mut Vec<u8>, depth: usize) {
    match input.view() {
        View::Missing => out.push(tag::MISSING),
        View::Null => out.push(tag::NULL),
        View::Bool(truth) => out.push(if truth { tag::TRUE } else { tag::FALSE }),
        View::Number(number) => {
            out.push(tag::NUMBER);
            sized(out, &number.lexeme());
        }
        View::String(text) => {
            out.push(tag::STRING);
            sized(out, text);
        }
        View::Array(_) | View::Object(_) if depth == tag::DEEPEST => out.push(tag::DEEPER),
        View::Array(elements) => {
            out.push(tag::ARRAY);
            let count = counted(out);
            let mut elements_written = 0_u64;
            for element in elements.iter() {
                written(element, out, depth + 1);
                elements_written += 1;
            }
            count_at(out, count, elements_written);
        }
        View::Object(members) => {
            out.push(tag::OBJECT);
            let count = counted(out);
            let mut members_written = 0_u64;
            members.each(&mut |name, value| {
                sized(out, name);
                written(value, out, depth + 1);
                members_written += 1;
            });
            count_at(out, count, members_written);
        }
    }
}

/// Room for a count, written once what it counts is: where it starts.
fn counted(out: &mut Vec<u8>) -> usize {
    let at = out.len();
    out.extend_from_slice(&[0; 8]);
    at
}

/// `count` at the room [`counted`] made at `at`.
fn count_at(out: &mut [u8], at: usize, count: u64) {
    out[at..at + 8].copy_from_slice(&count.to_le_bytes());
}

/// `text` after its length.
fn sized(out: &mut Vec<u8>, text: &str) {
    out.extend_from_slice(&(text.len() as u64).to_le_bytes());
    out.extend_from_slice(text.as_bytes());
}

#[cfg(test)]
mod tests {
    use super::{host_value, tag};
    use souther_native_abi as abi;

    /// The tags are the ones the generation this crate calls states.
    #[test]
    fn each_tag_is_the_generations() {
        assert_eq!(tag::MISSING, abi::HOST_VALUE_MISSING);
        assert_eq!(tag::NULL, abi::HOST_VALUE_NULL);
        assert_eq!(tag::FALSE, abi::HOST_VALUE_FALSE);
        assert_eq!(tag::TRUE, abi::HOST_VALUE_TRUE);
        assert_eq!(tag::STRING, abi::HOST_VALUE_STRING);
        assert_eq!(tag::NUMBER, abi::HOST_VALUE_NUMBER);
        assert_eq!(tag::ARRAY, abi::HOST_VALUE_ARRAY);
        assert_eq!(tag::OBJECT, abi::HOST_VALUE_OBJECT);
        assert_eq!(tag::DEEPER, abi::HOST_VALUE_DEEPER);
        assert_eq!(tag::DEEPEST, abi::HOST_VALUE_DEEPEST as usize);
    }

    /// A value is written as raoh views it: a number as its lexeme, a container with its count,
    /// and a container past the deepest as going on deeper.
    #[test]
    fn a_value_is_written_as_raoh_views_it() {
        let value: serde_json::Value =
            serde_json::from_str(r#"{"a":[null,true,1.50]}"#).expect("the text is JSON");
        let mut expected = vec![tag::OBJECT];
        expected.extend_from_slice(&1_u64.to_le_bytes());
        expected.extend_from_slice(&1_u64.to_le_bytes());
        expected.push(b'a');
        expected.push(tag::ARRAY);
        expected.extend_from_slice(&3_u64.to_le_bytes());
        expected.extend_from_slice(&[tag::NULL, tag::TRUE, tag::NUMBER]);
        expected.extend_from_slice(&4_u64.to_le_bytes());
        expected.extend_from_slice(b"1.50");
        assert_eq!(host_value(&value), expected);

        let mut deep = serde_json::Value::Array(Vec::new());
        for _ in 0..tag::DEEPEST {
            deep = serde_json::Value::Array(vec![deep]);
        }
        let mut expected = Vec::new();
        for _ in 0..tag::DEEPEST {
            expected.push(tag::ARRAY);
            expected.extend_from_slice(&1_u64.to_le_bytes());
        }
        expected.push(tag::DEEPER);
        assert_eq!(host_value(&deep), expected);
    }
}
