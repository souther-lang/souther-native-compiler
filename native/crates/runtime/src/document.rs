//! A document as the tree its events build, for a reader that asks for a member by its key.
//!
//! What the document says and nothing more: a number is the digits it was written with, a string
//! the text its escapes spell, an object its members in the order they were written. What is a
//! document at all is `souther-json-syntax`'s to say — one that names a member twice is none — and
//! what a place in one is read as is the generated reader's; this only holds the one for the other.
//!
//! On the heap and not in the arena. A tree is held for the length of one decode and dropped when
//! it ends, and a node of it is never what a Souther value is made of: a string read from one is
//! copied into the arena as a string of the runtime's own layout.
//!
//! Two kinds of document are read into one tree. Text a host was handed says of every place what
//! JSON says of it ([`parsed`]). A value of a host's own is handed as its Raoh observed it, in the
//! host value form ([`souther_native_abi::HOST_VALUE_FORM`], [`observed`]), which says more than
//! text can, and nothing a reading decides: a member that is not there, a number handed as a
//! binary float, what both an empty array and an empty object are (PHP's `[]`), and a value of no
//! kind of the input model, by the name Raoh gives it. Each is a place of its own here, and a
//! reader takes or refuses it as it takes or refuses any other: no place is read as another kind
//! than the one the host's Raoh observed.

use souther_json_syntax::{Event, Malformed, read};
use souther_native_abi::{
    HOST_VALUE_ARRAY, HOST_VALUE_CONTAINERS, HOST_VALUE_DEEPER, HOST_VALUE_DEEPEST,
    HOST_VALUE_EMPTY_ARRAY_OR_OBJECT, HOST_VALUE_FALSE, HOST_VALUE_FLOAT, HOST_VALUE_MISSING,
    HOST_VALUE_NULL, HOST_VALUE_NUMBER, HOST_VALUE_OBJECT, HOST_VALUE_STRING, HOST_VALUE_TRUE,
    HOST_VALUE_UNSUPPORTED,
};

// A host value nests as deep as text may, and no deeper.
const _: () = assert!(HOST_VALUE_DEEPEST as usize == souther_json_syntax::DEEPEST);

/// One place in a document.
#[derive(Debug, PartialEq)]
pub(crate) enum Node {
    /// A value that is not there, as a host hands a field's decoder one. Read as `null` is by every
    /// reader: as no value, which a reader of an optional value takes and any other refuses as
    /// `required`. Only a host value holds one.
    Missing,
    Null,
    Bool(bool),
    /// The lexeme of a JSON number.
    Number(Box<[u8]>),
    /// A number a host handed as a binary float, read as the float it is, and the lexeme of the
    /// decimal the host's Raoh reads it as, which is empty for an infinity or NaN and only for one.
    /// Only a host value holds one.
    Float(f64, Box<[u8]>),
    String(Box<[u8]>),
    Array(Vec<Node>),
    /// Each member's key, and what it holds. A key is text the document wrote, which is a place of
    /// the document as any string is, and read the way one is where a map's key is read as the
    /// key's own type.
    Object(Vec<(Key, Node)>),
    /// What a host's Raoh reads both as the empty array and as the empty object, as PHP's `[]`.
    /// Only a host value holds one.
    EmptyArrayOrObject,
    /// A value of no kind of the input model, by what the host's Raoh names it in an issue's
    /// `actual`. Only a host value holds one.
    Unsupported(Box<str>),
}

/// A member's key, as the string it was written as: always a [`Node::String`].
#[derive(Debug, PartialEq)]
pub(crate) struct Key(Node);

impl Key {
    fn of(written: impl IntoIterator<Item = u8>) -> Key {
        Key(Node::String(written.into_iter().collect()))
    }

    /// What was written, before anything was made of it.
    pub(crate) fn written(&self) -> &[u8] {
        match &self.0 {
            Node::String(bytes) => bytes,
            other => unreachable!("a key is made as a string, and this is {other:?}"),
        }
    }

    /// The key as a place of the document.
    pub(crate) fn node(&self) -> &Node {
        &self.0
    }
}

impl Node {
    /// What kind of place this is, as an issue names what was found where something else was
    /// wanted: the word of the input model's kind, and for a value of none what the host's Raoh
    /// named it. What PHP's `[]` is is named an array, as Raoh's PHP names it.
    pub(crate) fn kind(&self) -> &str {
        match self {
            Node::Missing => "missing",
            Node::Null => "null",
            Node::Bool(_) => "boolean",
            Node::Number(_) | Node::Float(..) => "number",
            Node::String(_) => "string",
            Node::Array(_) | Node::EmptyArrayOrObject => "array",
            Node::Object(_) => "object",
            Node::Unsupported(actual) => actual,
        }
    }

    /// Whether this is no value: `null`, or a value that is not there.
    pub(crate) fn is_absent(&self) -> bool {
        matches!(self, Node::Null | Node::Missing)
    }

    /// Whether this is an object.
    pub(crate) fn is_object(&self) -> bool {
        matches!(self, Node::Object(_) | Node::EmptyArrayOrObject)
    }

    /// How many elements this holds where it is an array, and none where it is not.
    pub(crate) fn length(&self) -> Option<usize> {
        match self {
            Node::Array(items) => Some(items.len()),
            Node::EmptyArrayOrObject => Some(0),
            _ => None,
        }
    }

    /// The element at `index` of this array, or none where this is no array or holds no such
    /// element.
    pub(crate) fn element(&self, index: usize) -> Option<&Node> {
        match self {
            Node::Array(items) => items.get(index),
            _ => None,
        }
    }

    /// The member of an object written under `key`; none where there is no such member, or where
    /// this is not an object. There is at most one: a document that names a member twice is
    /// refused before it is a tree.
    pub(crate) fn member(&self, key: &[u8]) -> Option<&Node> {
        self.members()
            .iter()
            .find(|(written, _)| written.written() == key)
            .map(|(_, value)| value)
    }

    /// Every member of an object, in the order they were written; none where this is not an object.
    pub(crate) fn members(&self) -> &[(Key, Node)] {
        match self {
            Node::Object(members) => members,
            _ => &[],
        }
    }
}

/// A container whose closing has not been read yet, holding what it has been given so far.
enum Open {
    Array(Vec<Node>),
    Object(Vec<(Key, Node)>, Option<Key>),
}

/// The document the text `bytes` are, or where they stopped being one.
///
/// Built with a stack of its own rather than a frame per level, so reading a document takes no
/// more native stack however it nests. How deep one may be is the parser's to limit, and whether
/// the bytes are one document at all is the parser's to say: the root built here is answered only
/// once [`read`] has answered that nothing follows it.
pub(crate) fn parsed(bytes: &[u8]) -> Result<Node, Malformed> {
    let mut open: Vec<Open> = Vec::new();
    let mut root = None;
    read(bytes, |event| {
        let whole = match event {
            Event::Null => Node::Null,
            Event::Bool(truth) => Node::Bool(truth),
            Event::Number(written) => Node::Number(written.into()),
            Event::String(text) => Node::String(text.bytes().collect()),
            Event::BeginArray => {
                open.push(Open::Array(Vec::new()));
                return;
            }
            Event::BeginObject => {
                open.push(Open::Object(Vec::new(), None));
                return;
            }
            Event::Key(text) => {
                match open.last_mut() {
                    Some(Open::Object(_, key)) => *key = Some(Key::of(text.bytes())),
                    _ => unreachable!("the parser answers a key only inside an object"),
                }
                return;
            }
            Event::EndArray => match open.pop() {
                Some(Open::Array(items)) => Node::Array(items),
                _ => unreachable!("the parser closes only the array that is open"),
            },
            Event::EndObject => match open.pop() {
                Some(Open::Object(members, _)) => Node::Object(members),
                _ => unreachable!("the parser closes only the object that is open"),
            },
        };
        match open.last_mut() {
            None => root = Some(whole),
            Some(Open::Array(items)) => items.push(whole),
            Some(Open::Object(members, key)) => {
                let key = key
                    .take()
                    .expect("the parser answers a key before a member's value");
                members.push((key, whole));
            }
        }
    })?;
    Ok(root.expect("a document the parser read whole has a root"))
}

/// Why bytes handed as a host value are no tree.
#[derive(Debug, PartialEq, Eq)]
pub(crate) enum Unobserved {
    /// The value nests deeper than the form carries ([`HOST_VALUE_DEEPER`]), as text that nests
    /// deeper than a document may is no document.
    Deeper,
    /// The bytes are not the host value form, or hold what no Raoh observes: the binding that
    /// wrote them broke the form, and no input was handed.
    Unreadable,
}

/// A container of a host value whose places have not all been read yet: what it holds so far, how
/// many places are left, and the key it is a member under where it is one.
enum Filling<'a> {
    Array {
        items: Vec<Node>,
        left: u64,
        named: Option<Key>,
    },
    Object {
        members: Vec<(Key, Node)>,
        left: u64,
        named: Option<Key>,
        keys: std::collections::BTreeSet<&'a [u8]>,
    },
}

/// Bytes of the host value form, read from the front.
struct Form<'a> {
    bytes: &'a [u8],
}

impl<'a> Form<'a> {
    fn take(&mut self, count: usize) -> Result<&'a [u8], Unobserved> {
        if count > self.bytes.len() {
            return Err(Unobserved::Unreadable);
        }
        let (taken, rest) = self.bytes.split_at(count);
        self.bytes = rest;
        Ok(taken)
    }

    fn byte(&mut self) -> Result<u8, Unobserved> {
        Ok(self.take(1)?[0])
    }

    fn eight(&mut self) -> Result<u64, Unobserved> {
        let taken = self.take(8)?;
        Ok(u64::from_le_bytes(taken.try_into().expect("eight bytes")))
    }

    /// How many places a container says it holds: never more than bytes are left, since each
    /// place takes one at least, so a count no bytes back is refused before room is made for it.
    fn count(&mut self) -> Result<u64, Unobserved> {
        let count = self.eight()?;
        if count > self.bytes.len() as u64 {
            return Err(Unobserved::Unreadable);
        }
        Ok(count)
    }

    /// Bytes a length says follow it.
    fn sized(&mut self) -> Result<&'a [u8], Unobserved> {
        let length = usize::try_from(self.eight()?).map_err(|_| Unobserved::Unreadable)?;
        self.take(length)
    }

    /// Text a length says follows it, which is UTF-8 or no text a Raoh observes.
    fn text(&mut self) -> Result<&'a str, Unobserved> {
        std::str::from_utf8(self.sized()?).map_err(|_| Unobserved::Unreadable)
    }
}

/// Whether `lexeme` is a JSON number and nothing else.
fn is_number(lexeme: &[u8]) -> bool {
    let mut numbers = 0;
    let mut others = 0;
    let read = read(lexeme, |event| match event {
        Event::Number(_) => numbers += 1,
        _ => others += 1,
    });
    read.is_ok() && numbers == 1 && others == 0
}

/// The tree a host value is, as the bytes of the host value form write it
/// ([`souther_native_abi::HOST_VALUE_FORM`]), or why it is none.
///
/// Built with a stack of its own, as [`parsed`] is. A container past [`HOST_VALUE_DEEPEST`] that
/// the host did not write as [`HOST_VALUE_DEEPER`] is a form broken, and so is an object that
/// names a member twice: no Raoh observes either. A form that is broken anywhere is
/// [`Unobserved::Unreadable`], whatever else it holds, and one that is not and goes deeper
/// somewhere is [`Unobserved::Deeper`].
pub(crate) fn observed(bytes: &[u8]) -> Result<Node, Unobserved> {
    let mut form = Form { bytes };
    let mut open: Vec<Filling> = Vec::new();
    let mut deeper = false;
    let root = 'places: loop {
        let key = match open.last_mut() {
            Some(Filling::Object { keys, .. }) => {
                let key = form.text()?.as_bytes();
                if !keys.insert(key) {
                    return Err(Unobserved::Unreadable);
                }
                Some(Key::of(key.iter().copied()))
            }
            _ => None,
        };
        let tag = form.byte()?;
        if HOST_VALUE_CONTAINERS.contains(&tag) && open.len() == HOST_VALUE_DEEPEST as usize {
            return Err(Unobserved::Unreadable);
        }
        let mut whole = match tag {
            HOST_VALUE_MISSING => Node::Missing,
            HOST_VALUE_NULL => Node::Null,
            HOST_VALUE_FALSE => Node::Bool(false),
            HOST_VALUE_TRUE => Node::Bool(true),
            HOST_VALUE_STRING => Node::String(form.text()?.as_bytes().into()),
            HOST_VALUE_NUMBER => {
                let lexeme = form.sized()?;
                if !is_number(lexeme) {
                    return Err(Unobserved::Unreadable);
                }
                Node::Number(lexeme.into())
            }
            HOST_VALUE_FLOAT => {
                let float = f64::from_bits(form.eight()?);
                let decimal = form.sized()?;
                let read_as_one = if float.is_finite() {
                    is_number(decimal)
                } else {
                    decimal.is_empty()
                };
                if !read_as_one {
                    return Err(Unobserved::Unreadable);
                }
                Node::Float(float, decimal.into())
            }
            HOST_VALUE_EMPTY_ARRAY_OR_OBJECT => Node::EmptyArrayOrObject,
            HOST_VALUE_UNSUPPORTED => Node::Unsupported(form.text()?.into()),
            HOST_VALUE_DEEPER => {
                deeper = true;
                Node::Null
            }
            HOST_VALUE_ARRAY => match form.count()? {
                0 => Node::Array(Vec::new()),
                left => {
                    open.push(Filling::Array {
                        items: Vec::new(),
                        left,
                        named: key,
                    });
                    continue;
                }
            },
            HOST_VALUE_OBJECT => match form.count()? {
                0 => Node::Object(Vec::new()),
                left => {
                    open.push(Filling::Object {
                        members: Vec::new(),
                        left,
                        named: key,
                        keys: Default::default(),
                    });
                    continue;
                }
            },
            _ => return Err(Unobserved::Unreadable),
        };
        // The place read is the next of the container open around it, which is whole once it has
        // as many as it said, and is then the next place of the one around it under the key it
        // was named by.
        let mut key = key;
        loop {
            match open.last_mut() {
                None => break 'places whole,
                Some(Filling::Array { items, left, .. }) => {
                    items.push(whole);
                    *left -= 1;
                    if *left > 0 {
                        continue 'places;
                    }
                }
                Some(Filling::Object { members, left, .. }) => {
                    members.push((key.take().expect("a member's key is read before it"), whole));
                    *left -= 1;
                    if *left > 0 {
                        continue 'places;
                    }
                }
            }
            (whole, key) = match open.pop() {
                Some(Filling::Array { items, named, .. }) => (Node::Array(items), named),
                Some(Filling::Object { members, named, .. }) => (Node::Object(members), named),
                None => unreachable!("a container was open"),
            };
        }
    };
    if !form.bytes.is_empty() {
        return Err(Unobserved::Unreadable);
    }
    if deeper {
        return Err(Unobserved::Deeper);
    }
    Ok(root)
}

#[cfg(test)]
mod tests {
    use super::{Key, Node, Unobserved, observed, parsed};
    use souther_native_abi::*;

    /// The host value form, written as a test spells it: each place a tag and what it holds.
    #[derive(Default)]
    struct Written(Vec<u8>);

    impl Written {
        fn tag(mut self, tag: u8) -> Self {
            self.0.push(tag);
            self
        }

        fn eight(mut self, value: u64) -> Self {
            self.0.extend(value.to_le_bytes());
            self
        }

        fn text(self, text: &[u8]) -> Self {
            let mut written = self.eight(text.len() as u64);
            written.0.extend(text);
            written
        }

        fn string(self, text: &[u8]) -> Self {
            self.tag(HOST_VALUE_STRING).text(text)
        }

        fn number(self, lexeme: &[u8]) -> Self {
            self.tag(HOST_VALUE_NUMBER).text(lexeme)
        }

        fn array(self, count: u64) -> Self {
            self.tag(HOST_VALUE_ARRAY).eight(count)
        }

        fn object(self, count: u64) -> Self {
            self.tag(HOST_VALUE_OBJECT).eight(count)
        }

        fn observed(&self) -> Result<Node, Unobserved> {
            observed(&self.0)
        }
    }

    fn string(text: &[u8]) -> Node {
        Node::String(text.into())
    }

    /// Every kind a host's Raoh observes is a place of its own, and a member's key, a container in
    /// a container and the order of members are as they were written.
    #[test]
    fn a_host_value_is_the_tree_its_raoh_observed() {
        let written = Written::default()
            .object(3)
            .text(b"a")
            .array(8)
            .tag(HOST_VALUE_MISSING)
            .tag(HOST_VALUE_NULL)
            .tag(HOST_VALUE_TRUE)
            .tag(HOST_VALUE_FALSE)
            .number(b"1.50")
            .tag(HOST_VALUE_FLOAT)
            .eight(1.5f64.to_bits())
            .text(b"1.5")
            .tag(HOST_VALUE_EMPTY_ARRAY_OR_OBJECT)
            .tag(HOST_VALUE_UNSUPPORTED)
            .text(b"byte[]")
            .text(b"0")
            .object(1)
            .text(b"c")
            .array(0)
            .text(b"b")
            .string(b"x");
        assert_eq!(
            written.observed(),
            Ok(Node::Object(vec![
                (
                    Key::of(*b"a"),
                    Node::Array(vec![
                        Node::Missing,
                        Node::Null,
                        Node::Bool(true),
                        Node::Bool(false),
                        Node::Number(b"1.50".as_slice().into()),
                        Node::Float(1.5, b"1.5".as_slice().into()),
                        Node::EmptyArrayOrObject,
                        Node::Unsupported("byte[]".into()),
                    ])
                ),
                (
                    Key::of(*b"0"),
                    Node::Object(vec![(Key::of(*b"c"), Node::Array(Vec::new()))])
                ),
                (Key::of(*b"b"), string(b"x")),
            ]))
        );
    }

    /// What no Raoh observes, and bytes that are not the form, are a form broken and not a value.
    #[test]
    fn bytes_that_are_not_the_form_are_unreadable() {
        let broken = [
            Written::default(),
            Written::default().tag(12),
            Written::default().tag(HOST_VALUE_NULL).tag(HOST_VALUE_NULL),
            Written::default().string(b"\xff"),
            Written::default().number(b"1.0x"),
            Written::default().number(b"01"),
            Written::default().number(b"\"1\""),
            Written::default().tag(HOST_VALUE_UNSUPPORTED).text(b"\xc3"),
            Written::default()
                .object(2)
                .text(b"a")
                .tag(HOST_VALUE_NULL)
                .text(b"a")
                .tag(HOST_VALUE_NULL),
            Written::default()
                .object(1)
                .text(b"\xff")
                .tag(HOST_VALUE_NULL),
            Written::default().array(2).tag(HOST_VALUE_NULL),
            Written::default().array(u64::MAX).tag(HOST_VALUE_NULL),
            Written::default().tag(HOST_VALUE_STRING).eight(u64::MAX),
            Written::default()
                .tag(HOST_VALUE_FLOAT)
                .eight(0)
                .text(b"0")
                .tag(HOST_VALUE_NULL),
            // A finite float with no decimal, a non-finite one with one, and a decimal that is no
            // JSON number: no Raoh reads a float so.
            Written::default().tag(HOST_VALUE_FLOAT).eight(0).text(b""),
            Written::default()
                .tag(HOST_VALUE_FLOAT)
                .eight(f64::NAN.to_bits())
                .text(b"0"),
            Written::default()
                .tag(HOST_VALUE_FLOAT)
                .eight(0)
                .text(b"NaN"),
        ];
        for written in broken {
            assert_eq!(
                written.observed(),
                Err(Unobserved::Unreadable),
                "{:?}",
                written.0
            );
        }
    }

    /// A container may nest as deep as text may, and the form says where a value goes deeper; one
    /// nested past that without saying so is a form broken. Each tag that opens a container counts
    /// a level, an empty one included, as `[]` and `{}` do in text: a writer that counts the same
    /// tags never writes a form the reading refuses as broken.
    #[test]
    fn a_host_value_nests_as_deep_as_text_and_says_where_it_goes_deeper() {
        let deepest = HOST_VALUE_DEEPEST as usize;
        let nested = |levels: usize| {
            let mut nested = Written::default();
            for _ in 0..levels {
                nested = nested.array(1);
            }
            nested
        };
        let empty = |written: Written, tag: u8| match tag {
            HOST_VALUE_ARRAY => written.array(0),
            HOST_VALUE_OBJECT => written.object(0),
            _ => written.tag(tag),
        };
        for &container in HOST_VALUE_CONTAINERS {
            for levels in [deepest - 2, deepest - 1] {
                assert!(
                    empty(nested(levels), container).observed().is_ok(),
                    "{container} inside {levels}"
                );
            }
            assert_eq!(
                empty(nested(deepest), container).observed(),
                Err(Unobserved::Unreadable),
                "{container} inside {deepest}, not written as going deeper"
            );
        }
        assert_eq!(
            nested(deepest).tag(HOST_VALUE_DEEPER).observed(),
            Err(Unobserved::Deeper)
        );
        assert!(nested(deepest).tag(HOST_VALUE_NULL).observed().is_ok());

        let text = |levels: usize, empty: &str| {
            format!("{}{empty}{}", "[".repeat(levels), "]".repeat(levels))
        };
        for empty in ["[]", "{}"] {
            assert!(parsed(text(deepest - 1, empty).as_bytes()).is_ok());
            assert!(parsed(text(deepest, empty).as_bytes()).is_err());
        }
    }

    /// A deeper place and a broken form in one value are a broken form: no input was handed.
    #[test]
    fn a_broken_form_is_unreadable_wherever_it_goes_deeper() {
        let written = Written::default().array(2).tag(HOST_VALUE_DEEPER).tag(13);
        assert_eq!(written.observed(), Err(Unobserved::Unreadable));
    }

    /// The kinds a reading names in `actual`, a value of none by what the host's Raoh named it,
    /// and what PHP's `[]` is taken as.
    #[test]
    fn each_place_is_named_and_taken_as_the_kind_observed() {
        assert_eq!(Node::Missing.kind(), "missing");
        assert_eq!(Node::Float(f64::NAN, Box::default()).kind(), "number");
        assert_eq!(Node::Unsupported("byte[]".into()).kind(), "byte[]");
        assert!(Node::Missing.is_absent());
        assert!(Node::Null.is_absent());

        let either = Node::EmptyArrayOrObject;
        assert_eq!(either.kind(), "array");
        assert!(either.is_object());
        assert_eq!(either.length(), Some(0));
        assert_eq!(either.element(0), None);
        assert!(either.members().is_empty());

        let listed = Node::Array(vec![string(b"a")]);
        assert!(!listed.is_object());
        assert!(listed.members().is_empty());
        let keyed = Node::Object(vec![(Key::of(*b"0"), string(b"a"))]);
        assert_eq!(keyed.length(), None);
        assert_eq!(keyed.element(0), None);
        assert_eq!(keyed.member(b"0"), Some(&string(b"a")));
    }

    #[test]
    fn a_document_is_the_tree_it_was_written_as() {
        let read = parsed(br#"{"a":[1,"x",null],"b":{"c":true}}"#).unwrap();
        assert_eq!(
            read,
            Node::Object(vec![
                (
                    Key::of(*b"a"),
                    Node::Array(vec![
                        Node::Number(b"1".as_slice().into()),
                        Node::String(b"x".as_slice().into()),
                        Node::Null,
                    ])
                ),
                (
                    Key::of(*b"b"),
                    Node::Object(vec![(Key::of(*b"c"), Node::Bool(true))])
                ),
            ])
        );
    }

    /// A member named twice is no document, and is refused where it is named the second time
    /// rather than read as either of its values: which of the two the writer meant is not in it.
    #[test]
    fn a_member_named_twice_is_no_document() {
        assert_eq!(parsed(br#"{"a":1,"a":2}"#).unwrap_err().at, 7);
    }

    #[test]
    fn where_a_document_stops_being_one_is_answered() {
        assert_eq!(parsed(b"[1,").unwrap_err().at, 3);
    }

    /// A whole value is not a document while anything but whitespace follows it, however early
    /// the tree was whole.
    #[test]
    fn a_value_followed_by_more_is_not_a_document() {
        assert_eq!(parsed(b"1 2").unwrap_err().at, 2);
        assert_eq!(parsed(b"1x").unwrap_err().at, 1);
        assert_eq!(parsed(b"nulls").unwrap_err().at, 4);
        assert_eq!(parsed(b"{}x").unwrap_err().at, 2);
        assert_eq!(parsed(br#"{"a":1}{"b":2}"#).unwrap_err().at, 7);
        assert_eq!(parsed(b" {} \n").unwrap(), Node::Object(Vec::new()));
    }

    /// Text says which kind a container is, and an empty object is no array.
    #[test]
    fn text_says_which_kind_every_container_is() {
        assert!(parsed(b"{}").unwrap().is_object());
        assert_eq!(parsed(b"{}").unwrap().length(), None);
        assert_eq!(parsed(br#"{"0":1}"#).unwrap().length(), None);
        assert!(!parsed(b"[]").unwrap().is_object());
        assert_eq!(parsed(b"[]").unwrap().length(), Some(0));
    }
}
