//! What a host can call, said once: every function a host reaches in the object and in the
//! runtime, with what each takes and answers, and the part of the model each one reaches.
//!
//! A function is put here where it is emitted, by the code that emits it, and from nothing else.
//! What the object defines for a host and what this says it defines are then one decision, made in
//! one place: a condition added to what is emitted is a condition on what is described, and nothing
//! works the surface out a second time from the program. What the model is — a module's types, their
//! fields and cases, what a behavior takes — is read off the document, since that is a description
//! and not a decision about what is emitted.
//!
//! Everything a host is handed is a projection of the [`Manifest`] this makes: the header's
//! declarations ([`declarations`]), the manifest itself, and what a shared library exports
//! ([`exported`]). None of them is written from anything else, so none of them can say a function
//! the others do not.
//!
//! The manifest is not the document the Java half wrote. That one is a protocol between two halves
//! of one compiler, versioned by [`TRANSPORT_VERSION`](crate::transport::TRANSPORT_VERSION), and the
//! manifest is what a binding for a host language is written against. A reference to a declared
//! type is the key the document reaches it by and never leaves it: the manifest says the module
//! and the name apart, read off the declaration.

use crate::manifest::{self, Carried, Manifest, Parameter, Reach, Refusal, Shape, Word};
use crate::transport::{self, AbortKind, Case, Declaration, Prim, Ty};
use crate::{Declared, POINTER, index, native_status};
use anyhow::{Result, bail};
use cranelift::codegen::ir::{self, AbiParam, types};
use cranelift::codegen::isa::CallConv;
use cranelift::module::{Linkage, Module};
use cranelift::object::ObjectModule;
use object::{Object, ObjectSection};
use souther_native_abi::{
    ABI_GENERATION, ADMISSION_STATUSES, ANSWERED, DECODED_ISSUES, DECODED_MALFORMED,
    DECODED_UNREADABLE, DECODED_VALUE, EXECUTION_STATUSES, HOST_CASES, HOST_RUNTIME, HOST_STATUSES,
    HostEntry, HostLeaf, HostParameter, HostShape, HostWord, Representation,
};
use std::collections::BTreeMap;
use target_lexicon::BinaryFormat;

/// A function a host calls, as it is emitted: its symbol, which is its name in C, and what it
/// takes and answers.
#[derive(Clone, Debug)]
pub(crate) struct HostFunction {
    pub symbol: String,
    pub takes: Vec<HostParameter>,
    pub answers: Option<HostWord>,
}

impl HostFunction {
    /// A function of the kind `entry` is, under `symbol`: over what crosses as `over` and answering
    /// what crosses as `answered`, where the kind is over or answers anything.
    pub(crate) fn of(
        entry: &HostEntry,
        symbol: String,
        over: &[HostShape],
        answered: Option<&HostShape>,
    ) -> Self {
        HostFunction {
            symbol,
            takes: entry.takes(over, answered),
            answers: entry.answers,
        }
    }

    /// The signature the function is emitted under, read off what a host is told it takes and
    /// answers, so the two cannot differ.
    pub(crate) fn signature(&self, call_conv: CallConv) -> ir::Signature {
        signature_of(&self.takes, self.answers, call_conv)
    }

    /// What a host is told of it.
    fn described(&self) -> manifest::Function {
        manifest::Function {
            name: self.symbol.clone(),
            takes: self.takes.iter().copied().map(Parameter::from).collect(),
            answers: self.answers.map(Word::from),
        }
    }
}

/// What a host runs a row through, by the kind of row: one stating an answer, or why the object
/// cannot hold an answer to it, and one whose answer is owed.
pub(crate) enum RowRun {
    Asserted(Result<HostFunction, Refusal>),
    Owed(HostFunction),
}

/// A behavior's or a published value's call as it is emitted, and the shape each value it takes and
/// answers crosses in, which is what the manifest says beside it.
#[derive(Clone, Debug)]
pub(crate) struct HostCall {
    pub function: HostFunction,
    pub takes: Vec<HostShape>,
    pub answers: HostShape,
}

impl HostCall {
    fn described(&self) -> manifest::Call {
        manifest::Call {
            function: self.function.described(),
            signature: signature(&self.takes, &self.answers),
        }
    }
}

/// What takes `takes` and answers `answers`, as the manifest says a signature.
fn signature(takes: &[HostShape], answers: &HostShape) -> manifest::Signature {
    manifest::Signature {
        takes: takes.iter().map(|it| it.into()).collect(),
        answers: Box::new(answers.into()),
    }
}

/// What reaches a value as `reach` has it, or why nothing does, as the manifest says it.
fn reach<T, U>(reach: Result<T, Refusal>, described: impl FnOnce(T) -> U) -> Reach<U> {
    match reach {
        Ok(it) => Reach::Available(described(it)),
        Err(refusal) => Reach::Unavailable(refusal),
    }
}

/// The type of a function a host writes to answer a call — a behavior with no body, or a function
/// value of its own — as it is called: what C calls a pointer to one, and what it takes and answers.
/// Nothing is defined under the name.
#[derive(Clone, Debug)]
pub(crate) struct HostImplementation {
    pub type_name: String,
    pub takes: Vec<HostParameter>,
    pub answers: HostWord,
}

impl HostImplementation {
    /// The signature it is called under, read off what a host is told it takes and answers.
    pub(crate) fn signature(&self, call_conv: CallConv) -> ir::Signature {
        signature_of(&self.takes, Some(self.answers), call_conv)
    }

    /// What a host is told of it.
    fn described(&self) -> manifest::Implementation {
        manifest::Implementation {
            type_name: self.type_name.clone(),
            takes: self.takes.iter().copied().map(Parameter::from).collect(),
            answers: self.answers.into(),
        }
    }
}

/// A signature of what a host hands over and is handed, whichever side of the call a host is on.
fn signature_of(
    takes: &[HostParameter],
    answers: Option<HostWord>,
    call_conv: CallConv,
) -> ir::Signature {
    let mut signature = ir::Signature::new(call_conv);
    for taken in takes {
        signature.params.push(AbiParam::new(match taken {
            HostParameter::Given(word) => machine(*word),
            HostParameter::Room(_) | HostParameter::Slice(_) => POINTER,
        }));
    }
    if let Some(word) = answers {
        signature.returns.push(AbiParam::new(machine(word)));
    }
    signature
}

/// What a word is on the machine, as `souther_native_abi` says it is.
pub(crate) fn machine(word: HostWord) -> types::Type {
    match word.representation() {
        Representation::U8 => types::I8,
        Representation::U32 | Representation::I32 => types::I32,
        Representation::I64 => types::I64,
        Representation::Address => POINTER,
    }
}

/// What a word is called in the header. An address a host never reads behind is a pointer to a
/// struct nothing defines, so that a C compiler refuses one where another was meant; a number is
/// the type its representation is ([`Representation::c`]), and a status the typedef of one.
fn c_word(word: Word) -> &'static str {
    match word {
        Word::Status => "souther_status",
        Word::Bytes => "const uint8_t *",
        Word::Value => "souther_value",
        Word::String => "souther_string",
        Word::Decimal => "souther_decimal",
        Word::Date => "souther_date",
        Word::Time => "souther_time",
        Word::DateTime => "souther_datetime",
        Word::Instant => "souther_instant",
        Word::Decoded => "souther_decoded",
        Word::Issue => "souther_issue",
        Word::List => "souther_list",
        Word::Requirements => "const souther_capability *const *",
        Word::Capability => "souther_capability",
        Word::Userdata => "void *",
        Word::Function => "souther_function",
        Word::Int | Word::Bool | Word::Case | Word::Outcome | Word::Count | Word::Scope => {
            HostWord::from(word).representation().c()
        }
    }
}

/// A pointer to what C calls a word, spelt the way the header spells one.
fn pointer_to(word: &str) -> String {
    if word.ends_with('*') {
        format!("{word}*")
    } else {
        format!("{word} *")
    }
}

/// A pointer to as many of what C calls a word as are read through it, none of them written.
fn slice_of(word: &str) -> String {
    if word.ends_with('*') {
        format!("{word} const *")
    } else {
        format!("const {word} *")
    }
}

/// A function as the header declares it.
fn declared(function: &manifest::Function) -> String {
    let answers = function.answers.map_or("void", c_word);
    format!(
        "{answers}{}{}({});",
        if answers.ends_with('*') { "" } else { " " },
        function.name,
        parameters(&function.takes)
    )
}

/// What a function takes, as C writes it between the parentheses.
fn parameters(takes: &[Parameter]) -> String {
    let taken: Vec<String> = takes
        .iter()
        .map(|taken| match taken {
            Parameter::Given(word) => c_word(*word).to_string(),
            Parameter::Room(word) => pointer_to(c_word(*word)),
            Parameter::Slice(word) => slice_of(c_word(*word)),
        })
        .collect();
    if taken.is_empty() {
        "void".to_string()
    } else {
        taken.join(", ")
    }
}

/// What a host implements a behavior as, and makes a capability of one through, as the header
/// declares them: the pointer's type, named, and the function taking one, with what a host owes
/// what it hands over.
fn declared_injection(injection: &manifest::Injection) -> String {
    let implementation = &injection.implementation;
    let answers = c_word(implementation.answers);
    let pointer = &implementation.type_name;
    format!(
        "typedef {answers} (*{pointer})({});\n\
         /* The rooms, the function and what it is handed stay as they are while the capability may be called. */\n\
         void {}(souther_capability *, souther_hosted *, {pointer}, void *);",
        parameters(&implementation.takes),
        injection.implement
    )
}

/// What a host implements a function value of one shape as, and makes one through, as the header
/// declares them, with what a host owes what it hands over.
fn declared_function(making: &manifest::FunctionMaking) -> String {
    let implementation = &making.implementation;
    let answers = c_word(implementation.answers);
    let pointer = &implementation.type_name;
    format!(
        "typedef {answers} (*{pointer})({});\n\
         /* The room, the function and what it is handed stay as they are while the value may be called. */\n\
         souther_function {}(souther_hosted_function *, {pointer}, void *);",
        parameters(&implementation.takes),
        making.implement
    )
}

/// What one object makes reachable to a host, module by module.
#[derive(Default)]
pub(crate) struct Surface {
    modules: BTreeMap<String, manifest::Module>,
}

/// A published declaration, and whichever of the functions a host reaches one through the object
/// defines for it, gathered while they are emitted.
pub(crate) struct DeclarationSurface {
    name: String,
    kind: Kind,
    fields: Vec<(String, manifest::Type, Option<Reach<manifest::Read>>)>,
    construct: Option<Reach<manifest::Construct>>,
    case: Option<manifest::Function>,
    decode: Option<manifest::Function>,
    decode_host: Option<manifest::Function>,
    encode: Option<manifest::Function>,
}

/// Which of the declaration's kinds it is, with what only that kind has.
enum Kind {
    Product,
    Newtype,
    Unit,
    Sum(Vec<manifest::Case>),
}

impl DeclarationSurface {
    /// A declaration as the model says it, with none of its functions yet.
    pub(crate) fn of(declaration: &Declaration, declared: &Declared) -> DeclarationSurface {
        let kind = match declaration {
            Declaration::Product { .. } => Kind::Product,
            Declaration::Newtype { .. } => Kind::Newtype,
            Declaration::Unit { .. } => Kind::Unit,
            Declaration::Sum { cases, .. } => {
                Kind::Sum(cases.iter().map(|case| case_of(case, declared)).collect())
            }
        };
        DeclarationSurface {
            name: declaration.name().to_string(),
            kind,
            fields: declaration
                .fields()
                .iter()
                .map(|field| {
                    (
                        field.name.clone(),
                        type_of(&field.codec.ty(), declared),
                        None,
                    )
                })
                .collect(),
            construct: None,
            case: None,
            decode: None,
            decode_host: None,
            encode: None,
        }
    }

    /// A host builds it through `function`, handing over each field in the shape `takes` says.
    pub(crate) fn constructed_by(&mut self, function: HostFunction, takes: Vec<HostShape>) {
        self.construct = Some(Reach::Available(manifest::Construct {
            function: function.described(),
            takes: takes.iter().map(|it| it.into()).collect(),
        }));
    }

    /// A host builds none, for why `refusal` says.
    pub(crate) fn not_constructed(&mut self, refusal: Refusal) {
        self.construct = Some(Reach::Unavailable(refusal));
    }

    pub(crate) fn cased_by(&mut self, function: &HostFunction) {
        self.case = Some(function.described());
    }

    pub(crate) fn decoded_by(&mut self, function: &HostFunction) {
        self.decode = Some(function.described());
    }

    pub(crate) fn host_value_decoded_by(&mut self, function: &HostFunction) {
        self.decode_host = Some(function.described());
    }

    pub(crate) fn encoded_by(&mut self, function: &HostFunction) {
        self.encode = Some(function.described());
    }

    /// The field at `at` is read by `function`, and crosses in `shape`.
    pub(crate) fn field_read_by(&mut self, at: usize, function: HostFunction, shape: HostShape) {
        self.fields[at].2 = Some(Reach::Available(manifest::Read {
            function: function.described(),
            answers: (&shape).into(),
        }));
    }

    /// The field at `at` is read by nothing, for why `refusal` says.
    pub(crate) fn field_not_read(&mut self, at: usize, refusal: Refusal) {
        self.fields[at].2 = Some(Reach::Unavailable(refusal));
    }

    /// The declaration as the manifest says it. A function a kind has no place for is this
    /// compiler having emitted one it should not have, and a field or a kind built from fields
    /// said nothing of, one it forgot to say.
    fn described(self) -> manifest::Declaration {
        let DeclarationSurface {
            name,
            kind,
            fields,
            construct,
            case,
            decode,
            decode_host,
            encode,
        } = self;
        let no_case = |kind: &str| {
            assert!(case.is_none(), "a {kind} is not a sum and has no case");
        };
        let fields: Vec<manifest::Field> = fields
            .into_iter()
            .map(|(field, ty, read)| manifest::Field {
                read: read.unwrap_or_else(|| panic!("{name}.{field} was said to be read or not")),
                name: field,
                ty,
            })
            .collect();
        let constructed = |construct: Option<Reach<manifest::Construct>>| {
            construct.unwrap_or_else(|| panic!("{name} was said to be built or not"))
        };
        match kind {
            Kind::Product => {
                no_case("product");
                manifest::Declaration::Product {
                    construct: constructed(construct),
                    name,
                    fields,
                    decode,
                    decode_host,
                    encode,
                }
            }
            Kind::Newtype => {
                no_case("newtype");
                let [field] =
                    <[manifest::Field; 1]>::try_from(fields).expect("a newtype has one field");
                manifest::Declaration::Newtype {
                    construct: constructed(construct),
                    name,
                    field,
                    decode,
                    decode_host,
                    encode,
                }
            }
            Kind::Unit => {
                no_case("unit");
                assert!(fields.is_empty(), "a unit has no field");
                manifest::Declaration::Unit {
                    construct: constructed(construct),
                    name,
                    decode,
                    decode_host,
                    encode,
                }
            }
            Kind::Sum(cases) => {
                assert!(
                    fields.is_empty() && construct.is_none(),
                    "a sum is never built"
                );
                manifest::Declaration::Sum {
                    name,
                    cases,
                    case,
                    decode,
                    decode_host,
                    encode,
                }
            }
        }
    }
}

/// Each of `takes` under the name `names` gives it at the same place. The two were read as one list
/// ([`crate::transport::Target::names`]), and are paired back here.
fn named(names: &[String], takes: &[Ty], declared: &Declared) -> Vec<manifest::NamedParameter> {
    assert_eq!(
        names.len(),
        takes.len(),
        "a name was read beside every input it names"
    );
    names
        .iter()
        .zip(takes)
        .map(|(name, ty)| manifest::NamedParameter {
            name: name.clone(),
            ty: type_of(ty, declared),
        })
        .collect()
}

impl Surface {
    /// A published declaration of `module`, and what a host reaches it through.
    pub(crate) fn declaration(&mut self, module: &str, declaration: DeclarationSurface) {
        self.module(module)
            .declarations
            .push(declaration.described());
    }

    /// A published behavior this object defines, and what a host calls it through, where a host
    /// can hand it what it takes and take what it answers, or why it cannot.
    ///
    /// `names` are what its declaration calls what it takes, and none for a composition. `union` is
    /// where it answers a union no declaration names: the cases that descends to, and what a host
    /// asks which of them an answer is through, where it can.
    #[allow(clippy::too_many_arguments)]
    pub(crate) fn behavior(
        &mut self,
        module: &str,
        name: &str,
        names: Option<&[String]>,
        takes: &[Ty],
        answers: &Ty,
        union: Option<(&[transport::Case], Option<&HostFunction>)>,
        declared: &Declared,
        call: Result<HostCall, Refusal>,
    ) {
        let behavior = manifest::Behavior {
            name: name.to_string(),
            parameters: match names {
                Some(names) => manifest::Parameters::Named(named(names, takes, declared)),
                None => manifest::Parameters::Positional(
                    takes.iter().map(|ty| type_of(ty, declared)).collect(),
                ),
            },
            answers: manifest::Answer {
                ty: type_of(answers, declared),
                union: union.map(|(cases, case)| manifest::UnionAnswer {
                    cases: cases.iter().map(|it| case_of(it, declared)).collect(),
                    case: case.map(HostFunction::described),
                }),
            },
            call: reach(call, |it| it.described()),
        };
        self.module(module).behaviors.push(behavior);
    }

    /// A behavior this object defines that a host constructs the capabilities of what a call is
    /// made with out of, what it requires, and what a host makes a capability of it through, where
    /// something may require it.
    pub(crate) fn construction(
        &mut self,
        module: &str,
        name: &str,
        requires: &[transport::Requirement],
        bind: Option<&HostFunction>,
    ) {
        let construction = manifest::Construction {
            name: name.to_string(),
            requires: requires
                .iter()
                .map(|it| manifest::Required {
                    module: it.module.clone(),
                    name: it.name.clone(),
                })
                .collect(),
            bind: bind.map(HostFunction::described),
        };
        self.module(module).constructions.push(construction);
    }

    /// A behavior a module of this object declares with no body, which a host implements as
    /// `implementation` says and makes a capability of through `implement`.
    #[allow(clippy::too_many_arguments)]
    pub(crate) fn injection(
        &mut self,
        module: &str,
        name: &str,
        names: &[String],
        takes: &[Ty],
        answers: &Ty,
        declared: &Declared,
        crosses: (&[HostShape], &HostShape),
        implementation: &HostImplementation,
        implement: &str,
    ) {
        let injection = manifest::Injection {
            name: name.to_string(),
            parameters: named(names, takes, declared),
            answers: type_of(answers, declared),
            signature: signature(crosses.0, crosses.1),
            implementation: implementation.described(),
            implement: implement.to_string(),
            examples: Vec::new(),
        };
        self.module(module).injections.push(injection);
    }

    /// A row of `behavior`, which a host implements and which [`Surface::injection`] already put
    /// here, and what a host runs it through. A behavior's rows come here in the order they stand.
    pub(crate) fn example(
        &mut self,
        module: &str,
        behavior: &str,
        at: usize,
        identity: &crate::transport::RowIdentity,
        row: Result<RowRun, String>,
    ) {
        let row = match row {
            Ok(RowRun::Asserted(run)) => manifest::Row::Asserted(reach(run, |it| it.described())),
            Ok(RowRun::Owed(run)) => manifest::Row::Owed(run.described()),
            Err(why) => manifest::Row::Unreproducible(why),
        };
        let identity = match identity {
            crate::transport::RowIdentity::Named(name) => {
                manifest::RowIdentity::Named(name.clone())
            }
            crate::transport::RowIdentity::Unnamed(ordinal) => {
                manifest::RowIdentity::Unnamed(*ordinal)
            }
        };
        let injection = self
            .module(module)
            .injections
            .iter_mut()
            .find(|it| it.name == behavior)
            .expect("a row of a behavior a host implements follows the behavior onto the surface");
        injection
            .examples
            .push(manifest::Example { at, identity, row });
    }

    /// A value a module of this object publishes, and what a host reads it through, or why nothing
    /// does.
    pub(crate) fn value(
        &mut self,
        module: &str,
        name: &str,
        ty: &Ty,
        declared: &Declared,
        read: Result<HostCall, Refusal>,
    ) {
        let value = manifest::PublishedValue {
            name: name.to_string(),
            ty: type_of(ty, declared),
            read: reach(read, |it| it.described()),
        };
        self.module(module).values.push(value);
    }

    /// What a host builds a list of `module`'s through, where its elements cross in `element`, and
    /// reads one through, each where something crossing needs it.
    pub(crate) fn list(
        &mut self,
        module: &str,
        element: &HostShape,
        construct: Option<&HostFunction>,
        read: Option<&(HostFunction, HostFunction)>,
    ) {
        assert!(
            construct.is_some() || read.is_some(),
            "a list of {element:?} is built or read, or it has no functions"
        );
        self.module(module).lists.push(manifest::ListCrossing {
            element: element.into(),
            construct: construct.map(HostFunction::described),
            read: read.map(|(length, at)| manifest::ListRead {
                length: length.described(),
                at: at.described(),
            }),
        });
    }

    /// What a host calls a function value of `module`'s crossing in `function` through, and makes
    /// one of its own through, each where something crossing needs it.
    pub(crate) fn function(
        &mut self,
        module: &str,
        function: &HostShape,
        call: Option<&HostFunction>,
        make: Option<(&HostImplementation, &str)>,
    ) {
        let HostShape::Function { takes, answers } = function else {
            unreachable!("{function:?} is not how a function value crosses");
        };
        assert!(
            call.is_some() || make.is_some(),
            "a function of {function:?} is called or made, or it has no functions"
        );
        self.module(module)
            .functions
            .push(manifest::FunctionCrossing {
                signature: signature(takes, answers),
                call: call.map(HostFunction::described),
                make: make.map(|(implementation, implement)| manifest::FunctionMaking {
                    implementation: implementation.described(),
                    implement: implement.to_string(),
                }),
            });
    }

    fn module(&mut self, name: &str) -> &mut manifest::Module {
        self.modules
            .entry(name.to_string())
            .or_insert_with(|| manifest::Module {
                name: name.to_string(),
                behaviors: Vec::new(),
                constructions: Vec::new(),
                injections: Vec::new(),
                values: Vec::new(),
                declarations: Vec::new(),
                lists: Vec::new(),
                functions: Vec::new(),
            })
    }

    /// Puts what this object makes reachable to a host into the object itself, in a section of
    /// its own, so that whatever links it reads what it offers off it and from nothing else.
    ///
    /// The object is what a library is made of, and more than one build's object may go into one
    /// library: a build's object defines what reads and builds a value of a type it declares, and
    /// another build's object calls that. So what a library offers is what each of its objects
    /// carries, and one object built before another is described by itself rather than by a
    /// second reading of a program that build no longer has.
    ///
    /// What the object offers and was built against of other builds goes in beside it
    /// ([`crate::linkage`]): read off the same object, it is held to the same bytes that are linked.
    pub(crate) fn carry(&self, module: &mut ObjectModule, linkage: crate::linkage::Contract) {
        let carried = Carried {
            object: manifest::OBJECT,
            version: manifest::VERSION,
            abi: ABI_GENERATION,
            modules: self.modules.clone(),
            linkage,
        };
        let written =
            serde_json::to_vec(&carried).expect("what an object carries is JSON whatever it holds");
        let mut data = crate::data(written.into_boxed_slice());
        data.set_custom_section(match module.isa().triple().binary_format {
            BinaryFormat::Macho => "__DATA,__souther_host",
            _ => CARRIED,
        });
        // Kept by a link that strips what nothing refers to: nothing in the program refers to this.
        data.set_used(true);
        let id = module
            .declare_data("$host$surface", Linkage::Local, false, false)
            .unwrap_or_else(|refused| panic!("Cranelift refused a data object: {refused}"));
        module
            .define_data(id, &data)
            .unwrap_or_else(|refused| panic!("Cranelift refused a data object: {refused}"));
    }
}

/// The section an object carries its surface in, where its format has no segments; in Mach-O the
/// section of the same name, less its dot and with the two underscores Mach-O names take, in the
/// data segment.
const CARRIED: &str = ".souther_host";

/// What an object carries, read back out of it. `named` is what the object is called, for a
/// refusal to say which one it was.
pub(crate) fn carried_by(object: &[u8], named: &str) -> Result<Carried> {
    let file = object::File::parse(object)
        .map_err(|problem| anyhow::anyhow!("{named} is not an object: {problem}"))?;
    let section = match file.format() {
        object::BinaryFormat::MachO => "__souther_host",
        _ => CARRIED,
    };
    let Some(section) = file.section_by_name(section) else {
        bail!(
            "{named} carries no surface for a host: it is not an object this compiler built, or \
             one it built before an object carried one"
        );
    };
    let data = section
        .data()
        .map_err(|problem| anyhow::anyhow!("{named}: {problem}"))?;
    // What the section holds is the JSON, and whatever padding its alignment asked for after it.
    let end = data
        .iter()
        .rposition(|byte| *byte != 0)
        .map_or(0, |at| at + 1);
    Carried::read(&data[..end]).map_err(|problem| anyhow::anyhow!("{named} carries {problem}"))
}

/// The manifest of a library holding these modules.
pub(crate) fn manifest_of(modules: Vec<manifest::Module>) -> Result<Manifest> {
    constructs_whole(&modules)?;
    Ok(Manifest {
        format: manifest::FORMAT.to_string(),
        version: manifest::VERSION,
        abi: ABI_GENERATION,
        statuses: numbered(statuses()),
        outcomes: numbered(outcomes()),
        cases: case_crossings(),
        modules,
    })
}

/// The runtime's functions a host calls, as a header declares them: the ABI generation's, and not
/// the manifest's, which says only what a library is.
fn host_runtime() -> Vec<manifest::Function> {
    HOST_RUNTIME.iter().map(runtime_function).collect()
}

/// A function of the runtime's, as a header declares one.
fn runtime_function(function: &souther_native_abi::RuntimeFunction) -> manifest::Function {
    HostFunction {
        symbol: function.name.to_string(),
        takes: function.takes.to_vec(),
        answers: function.answers,
    }
    .described()
}

/// Every case no declaration names that the runtime has a token for and a host can cross, as the
/// manifest names it, with what a host makes and reads it through.
///
/// Walked from the cases themselves and found in [`HOST_CASES`] by the name the runtime's token is
/// defined under, which is the one place a case is spelt ([`crate::built_in_case`]). A case with
/// no token has no representation to carry, and a case with a token and no entry in
/// [`HOST_CASES`] has no external form: a `Rational` is held by objects and never handed to a
/// host. Both are left out.
fn case_crossings() -> Vec<manifest::CaseCrossing> {
    use transport::{LanguageCase as L, Prim as P};
    let primitives = [
        P::Int,
        P::String,
        P::Bool,
        P::Decimal,
        P::Rational,
        P::Date,
        P::Time,
        P::DateTime,
        P::Instant,
    ]
    .map(|prim| transport::Case::Primitive { prim });
    let language = [
        L::Some,
        L::None,
        L::DivisionByZero,
        L::NotANumber,
        L::NotADate,
        L::NotATime,
        L::NotWhole,
        L::NotAFiniteDecimal,
    ]
    .map(|case| transport::Case::Language { case });
    let crossings: Vec<manifest::CaseCrossing> = primitives
        .iter()
        .chain(&language)
        .filter_map(|case| {
            let name = crate::built_in_case(case);
            let crossing = HOST_CASES.iter().find(|it| it.case == name)?;
            Some(manifest::CaseCrossing {
                case: built_in(case),
                make: runtime_function(&crossing.make),
                read: crossing.read.as_ref().map(runtime_function),
            })
        })
        .collect();
    assert_eq!(
        crossings.len(),
        HOST_CASES.len(),
        "every case a host makes is one a case of the language has a token for"
    );
    crossings
}

/// A case no declaration names, as the manifest names it.
fn built_in(case: &transport::Case) -> manifest::Case {
    match case {
        transport::Case::Declared { declared } => {
            unreachable!("{declared} is named by its declaration, and has no case of the runtime's")
        }
        transport::Case::Primitive { prim } => manifest::Case::Primitive {
            name: primitive(*prim),
        },
        transport::Case::Language { case } => manifest::Case::Language {
            name: language_case(*case),
        },
    }
}

/// That a host can construct everything a behavior it constructs requires: each requirement of each
/// construction is a behavior a host implements, or one a host makes a capability of, of some object
/// the library holds.
///
/// A behavior reached through a capability is not a symbol the program names, so a library linked
/// without the object that makes one links all the same, and a host would find out when it built
/// the capability. Refused here instead, where the objects are put together.
///
/// What a host hands over for a requirement is a capability, and a construction is not one: a host
/// makes a capability of a construction only through its `bind`, which a composition has none of.
/// So a construction stands for a requirement exactly where it binds.
fn constructs_whole(modules: &[manifest::Module]) -> Result<()> {
    let mut capable = std::collections::HashSet::new();
    for module in modules {
        for injection in &module.injections {
            capable.insert((module.name.as_str(), injection.name.as_str()));
        }
        for construction in &module.constructions {
            if construction.bind.is_some() {
                capable.insert((module.name.as_str(), construction.name.as_str()));
            }
        }
    }
    for module in modules {
        for construction in &module.constructions {
            for required in &construction.requires {
                if !capable.contains(&(required.module.as_str(), required.name.as_str())) {
                    bail!(
                        "{}.{} requires {}.{}, of which no object linked makes a capability or \
                         asks a host to implement",
                        module.name,
                        construction.name,
                        required.module,
                        required.name
                    );
                }
            }
        }
    }
    Ok(())
}

/// The manifest as it is written.
pub(crate) fn written(manifest: &Manifest) -> String {
    let mut written =
        serde_json::to_string_pretty(manifest).expect("a manifest is JSON whatever it holds");
    written.push('\n');
    written
}

/// Every function the manifest names, in the order the header declares them after the runtime's
/// own ([`host_runtime`]).
fn functions(manifest: &Manifest) -> impl Iterator<Item = &manifest::Function> {
    let modules = manifest.modules.iter().flat_map(|module| {
        let behaviors = module.behaviors.iter().flat_map(behavior_functions);
        let constructions = module
            .constructions
            .iter()
            .filter_map(|it| it.bind.as_ref());
        let values = module.values.iter().filter_map(|it| available(&it.read));
        let declarations = module.declarations.iter().flat_map(declaration_functions);
        let lists = module.lists.iter().flat_map(list_functions);
        let functions = module.functions.iter().filter_map(|it| it.call.as_ref());
        let rows = module.injections.iter().flat_map(row_functions);
        behaviors
            .chain(constructions)
            .chain(values)
            .chain(declarations)
            .chain(lists)
            .chain(functions)
            .chain(rows)
    });
    let cases = manifest
        .cases
        .iter()
        .flat_map(|it| std::iter::once(&it.make).chain(&it.read));
    cases.chain(modules)
}

/// Every function a row of a behavior a host implements is run through, in the order the rows
/// are written.
fn row_functions(injection: &manifest::Injection) -> impl Iterator<Item = &manifest::Function> {
    injection.examples.iter().filter_map(|it| match &it.row {
        manifest::Row::Asserted(Reach::Available(run)) | manifest::Row::Owed(run) => Some(run),
        manifest::Row::Asserted(Reach::Unavailable(_)) | manifest::Row::Unreproducible(_) => None,
    })
}

/// The function a call reaches through, where one does.
fn available(call: &Reach<manifest::Call>) -> Option<&manifest::Function> {
    match call {
        Reach::Available(call) => Some(&call.function),
        Reach::Unavailable(_) => None,
    }
}

/// Every function a behavior is reached through, in the order the header declares them: its call,
/// and which case its answer is.
fn behavior_functions(behavior: &manifest::Behavior) -> impl Iterator<Item = &manifest::Function> {
    let case = behavior
        .answers
        .union
        .as_ref()
        .and_then(|union| union.case.as_ref());
    available(&behavior.call).into_iter().chain(case)
}

/// Every function a list is reached through, in the order the header declares them.
fn list_functions(list: &manifest::ListCrossing) -> impl Iterator<Item = &manifest::Function> {
    let read = list.read.iter().flat_map(|it| [&it.length, &it.at]);
    list.construct.iter().chain(read)
}

/// Every function a declaration is reached through, in the order the header declares them.
///
/// Every field of every kind is named, with no rest pattern: a function a kind gains is then one
/// this has to be told about, rather than one the header and the exported symbols quietly leave
/// out.
fn declaration_functions(declaration: &manifest::Declaration) -> Vec<&manifest::Function> {
    // What builds it, where it is a kind built from fields, or which case a value is, where it is a
    // sum; then how it is read and written; then each field's reader.
    let (first, codec, fields) = match declaration {
        manifest::Declaration::Product {
            name: _,
            fields,
            construct,
            decode,
            decode_host,
            encode,
        } => (
            built_by(construct),
            [decode, decode_host, encode],
            &fields[..],
        ),
        manifest::Declaration::Newtype {
            name: _,
            field,
            construct,
            decode,
            decode_host,
            encode,
        } => (
            built_by(construct),
            [decode, decode_host, encode],
            std::slice::from_ref(field),
        ),
        manifest::Declaration::Unit {
            name: _,
            construct,
            decode,
            decode_host,
            encode,
        } => (built_by(construct), [decode, decode_host, encode], &[][..]),
        manifest::Declaration::Sum {
            name: _,
            cases: _,
            case,
            decode,
            decode_host,
            encode,
        } => (case.as_ref(), [decode, decode_host, encode], &[][..]),
    };
    first
        .into_iter()
        .chain(codec.into_iter().flatten())
        .chain(fields.iter().filter_map(|field| match &field.read {
            Reach::Available(it) => Some(&it.function),
            Reach::Unavailable(_) => None,
        }))
        .collect()
}

/// The function a value is built through, where one is.
fn built_by(construct: &Reach<manifest::Construct>) -> Option<&manifest::Function> {
    match construct {
        Reach::Available(it) => Some(&it.function),
        Reach::Unavailable(_) => None,
    }
}

/// Every symbol a shared library with this manifest exports: what a host calls, and nothing else.
///
/// What a host makes a capability of an implementation through is one of them. What it implements
/// is not: that is the host's own function, named in C and defined by nobody here.
pub(crate) fn exported(manifest: &Manifest) -> Vec<String> {
    let implements = manifest.modules.iter().flat_map(|module| {
        let injections = module.injections.iter().map(|it| &it.implement);
        let functions = module
            .functions
            .iter()
            .filter_map(|it| it.make.as_ref().map(|make| &make.implement));
        injections.chain(functions)
    });
    [
        souther_native_abi::GENERATION_QUERY,
        souther_native_abi::SURFACE_QUERY,
    ]
    .into_iter()
    .map(str::to_owned)
    .chain(host_runtime().into_iter().map(|function| function.name))
    .chain(
        functions(manifest)
            .map(|function| &function.name)
            .chain(implements)
            .cloned(),
    )
    .collect()
}

/// The declarations of every function a host calls, the typedefs they are written in, and the
/// numbers a host compares a status and a reading's outcome with, as C and nothing else: no
/// directive, no macro, nothing a reader of C declarations that has no preprocessor would have to
/// run one for. `int64_t` and the rest are named as `<stdint.h>` names them, which such a reader
/// knows, and a C compiler reads this after the header that includes that.
pub(crate) fn declarations(manifest: &Manifest) -> String {
    let mut written = format!(
        "/* What a host calls in a Souther program built by souther-native-compiler, and in the\n \
         * runtime it is linked with, as declarations and nothing else, for a reader of C\n \
         * declarations that has no preprocessor. A C or C++ compiler includes souther.h.\n \
         * souther.json describes the same functions in the model's terms. ABI generation {}. */\n\
         \n\
         typedef {} souther_status;\n\
         typedef const struct souther_value_ *souther_value;\n\
         typedef const struct souther_string_ *souther_string;\n\
         typedef const struct souther_decimal_ *souther_decimal;\n\
         typedef const struct souther_date_ *souther_date;\n\
         typedef const struct souther_time_ *souther_time;\n\
         typedef const struct souther_datetime_ *souther_datetime;\n\
         typedef const struct souther_instant_ *souther_instant;\n\
         typedef const struct souther_decoded_ *souther_decoded;\n\
         typedef const struct souther_issue_ *souther_issue;\n\
         typedef const struct souther_list_ *souther_list;\n\
         typedef const struct souther_function_ *souther_function;\n\
         \n",
        manifest.abi,
        HostWord::Status.representation().c()
    );
    // Room a host lays out and owns, and whose fields are the generated code's alone: as many
    // slots as it takes, and nothing a host could read or write (`HOST_STORAGE`).
    written.push_str(
        "/* Room a host lays out, owns and never reads: allocated by its name, handed over by its\n \
         * address, and written only by what makes the capability or the value. */\n",
    );
    for storage in souther_native_abi::HOST_STORAGE {
        written.push_str(&format!(
            "typedef struct {name} {{ uint64_t opaque[{slots}]; }} {name};\n",
            name = storage.name,
            slots = storage.slots
        ));
    }
    written.push('\n');
    let statuses: Vec<String> = in_order(&manifest.statuses)
        .into_iter()
        .map(|(name, number)| format!("    SOUTHER_{name} = {number}"))
        .collect();
    written.push_str(&format!("enum {{\n{}\n}};\n\n", statuses.join(",\n")));
    let outcomes: Vec<String> = in_order(&manifest.outcomes)
        .into_iter()
        .map(|(name, number)| format!("    SOUTHER_DECODED_{name} = {number}"))
        .collect();
    written.push_str(&format!("enum {{\n{}\n}};\n", outcomes.join(",\n")));

    written.push_str(&format!(
        "\n/* Which ABI generation this library answers to: asked before anything else, and the same\n \
         * in every generation. */\n{}\n",
        souther_native_abi::GENERATION_QUERY_DECLARED
    ));
    written.push_str(&format!(
        "\n/* Which manifest and declarations this library was linked beside: the digest of the two,\n \
         * {} bytes written through `out`, asked once the generation is the one a host calls. */\n{}\n",
        souther_native_abi::SURFACE_LENGTH,
        souther_native_abi::SURFACE_QUERY_DECLARED
    ));
    written.push_str("\n/* The runtime. */\n");
    for function in &host_runtime() {
        written.push_str(&declared(function));
        written.push('\n');
    }
    written.push_str("\n/* What a case no declaration names is made and read through. */\n");
    for crossing in &manifest.cases {
        for function in std::iter::once(&crossing.make).chain(&crossing.read) {
            written.push_str(&declared(function));
            written.push('\n');
        }
    }
    for module in &manifest.modules {
        let name = &module.name;
        written.push_str(&format!("\n/* {name} */\n"));
        for behavior in &module.behaviors {
            let functions: Vec<&manifest::Function> = behavior_functions(behavior).collect();
            if functions.is_empty() {
                continue;
            }
            written.push_str(&format!("/* behavior {name}.{} */\n", behavior.name));
            for function in functions {
                written.push_str(&declared(function));
                written.push('\n');
            }
        }
        for construction in &module.constructions {
            if let Some(bind) = &construction.bind {
                written.push_str(&format!("/* constructed {name}.{} */\n", construction.name));
                written.push_str(&declared(bind));
                written.push('\n');
            }
        }
        for injection in &module.injections {
            written.push_str(&format!("/* injected {name}.{} */\n", injection.name));
            written.push_str(&declared_injection(injection));
            written.push('\n');
            for run in row_functions(injection) {
                written.push_str(&declared(run));
                written.push('\n');
            }
        }
        for value in &module.values {
            if let Some(read) = available(&value.read) {
                written.push_str(&format!("/* value {name}.{} */\n", value.name));
                written.push_str(&declared(read));
                written.push('\n');
            }
        }
        for declaration in &module.declarations {
            let functions = declaration_functions(declaration);
            if functions.is_empty() {
                continue;
            }
            let (kind, declared_name) = match declaration {
                manifest::Declaration::Product { name, .. } => ("product", name),
                manifest::Declaration::Newtype { name, .. } => ("newtype", name),
                manifest::Declaration::Unit { name, .. } => ("unit", name),
                manifest::Declaration::Sum { name, .. } => ("sum", name),
            };
            written.push_str(&format!("/* {kind} {name}.{declared_name} */\n"));
            for function in functions {
                written.push_str(&declared(function));
                written.push('\n');
            }
        }
        for list in &module.lists {
            written.push_str(&format!(
                "/* a list whose element crosses as {} */\n",
                spelt(&list.element)
            ));
            for function in list_functions(list) {
                written.push_str(&declared(function));
                written.push('\n');
            }
        }
        for function in &module.functions {
            written.push_str(&format!(
                "/* a function value crossing as {} */\n",
                spelt(&Shape::Function(function.signature.clone()))
            ));
            if let Some(call) = &function.call {
                written.push_str(&declared(call));
                written.push('\n');
            }
            if let Some(make) = &function.make {
                written.push_str(&declared_function(make));
                written.push('\n');
            }
        }
    }
    written
}

/// Names and the numbers they stand for, as the manifest holds them: each name once, and each
/// number once. Two names for one number is this compiler's own tables disagreeing — two reasons a
/// computation ended answered alike — and nothing a host reads could tell them apart, so it stops
/// here rather than reaching the manifest as two names and the header as whichever came last.
fn numbered<N: Copy + Ord>(pairs: Vec<(&str, N)>) -> BTreeMap<String, N> {
    let mut by_name = BTreeMap::new();
    let mut by_number = BTreeMap::new();
    for (name, number) in pairs {
        index::unique(&mut by_number, number, name);
        index::unique(&mut by_name, name.to_string(), number);
    }
    by_name
}

/// Names in the order of the numbers they stand for, every one of them.
fn in_order<N: Copy + Ord>(named: &BTreeMap<String, N>) -> Vec<(&str, N)> {
    let mut ordered: Vec<(&str, N)> = named
        .iter()
        .map(|(name, number)| (name.as_str(), *number))
        .collect();
    ordered.sort_by_key(|(_, number)| *number);
    ordered
}

/// Every status a generated function answers, by the name the header gives it.
fn statuses() -> Vec<(&'static str, u32)> {
    let mut statuses = vec![("ANSWERED", ANSWERED)];
    statuses.extend(
        AbortKind::ALL
            .iter()
            .map(|kind| (kind.spelt(), native_status(*kind))),
    );
    statuses.extend(HOST_STATUSES.iter().copied());
    statuses.extend(EXECUTION_STATUSES.iter().copied());
    statuses.extend(ADMISSION_STATUSES.iter().copied());
    statuses
}

/// Every outcome a reading comes to, by the name the header gives it.
fn outcomes() -> Vec<(&'static str, i32)> {
    vec![
        ("VALUE", DECODED_VALUE),
        ("ISSUES", DECODED_ISSUES),
        ("MALFORMED", DECODED_MALFORMED),
        ("UNREADABLE", DECODED_UNREADABLE),
    ]
}

/// A type as the manifest says it: what it is in the model, and never a key of the document's.
fn type_of(ty: &Ty, declared: &Declared) -> manifest::Type {
    let each = |types: &[Ty]| types.iter().map(|it| type_of(it, declared)).collect();
    let boxed = |ty: &Ty| Box::new(type_of(ty, declared));
    match ty {
        Ty::Prim { prim } => manifest::Type::Primitive {
            name: primitive(*prim),
        },
        Ty::Ref {
            named: Case::Declared { declared: key },
        } => {
            let declaration = declared.laid(key);
            manifest::Type::Declared {
                module: declaration.module().to_string(),
                name: declaration.name().to_string(),
            }
        }
        Ty::Union { union } => manifest::Type::Union {
            cases: union.iter().map(|case| case_of(case, declared)).collect(),
        },
        Ty::Option { option } => manifest::Type::Option { of: boxed(option) },
        Ty::Tuple { tuple } => manifest::Type::Tuple { of: each(tuple) },
        Ty::Fn { fn_ } => manifest::Type::Function {
            takes: each(&fn_.takes),
            answers: boxed(&fn_.answers),
        },
        Ty::List { list } => manifest::Type::List { of: boxed(list) },
        Ty::Set { set } => manifest::Type::Set { of: boxed(set) },
        Ty::Map { map } => manifest::Type::Map {
            key: boxed(&map.key),
            value: boxed(&map.value),
        },
        // A manifest describes what a module publishes, and `Coherent` refuses a published type that
        // writes a variable: a helper's body is the one place the checker leaves a type open.
        Ty::Var { var } => unreachable!(
            "the type variable {var} stands in a published type, which `Coherent` refuses"
        ),
        Ty::Nothing { .. } => manifest::Type::Nothing,
        Ty::Never { .. } => manifest::Type::Never,
        Ty::Ref {
            named: Case::Primitive { .. } | Case::Language { .. },
        } => unreachable!(
            "{} named as a type on its own is handed to no host (`whole`), since no behavior may \
             take or answer one on its own",
            ty.spelt()
        ),
    }
}

/// A shape, in the words a comment in the header says it in: the words of each leaf, and what an
/// optional, a product, a list and a function are made of, between brackets.
fn spelt(shape: &Shape) -> String {
    match shape {
        Shape::Leaf(leaf) => c_word(HostLeaf::from(*leaf).word().into()).to_string(),
        Shape::Option(of) => format!("an optional ({})", spelt(of)),
        Shape::Product(members) => format!(
            "({})",
            members.iter().map(spelt).collect::<Vec<_>>().join(", ")
        ),
        Shape::List(element) => format!("a list of ({})", spelt(element)),
        Shape::Function(signature) => format!(
            "a function of ({}) to ({})",
            signature
                .takes
                .iter()
                .map(spelt)
                .collect::<Vec<_>>()
                .join(", "),
            spelt(&signature.answers)
        ),
    }
}

/// A primitive as the manifest names it. Every one named, for the reason `machine_type` names
/// them.
fn primitive(prim: Prim) -> manifest::Primitive {
    match prim {
        Prim::Int => manifest::Primitive::Int,
        Prim::String => manifest::Primitive::String,
        Prim::Bool => manifest::Primitive::Bool,
        Prim::Decimal => manifest::Primitive::Decimal,
        Prim::Rational => manifest::Primitive::Rational,
        Prim::Date => manifest::Primitive::Date,
        Prim::Time => manifest::Primitive::Time,
        Prim::DateTime => manifest::Primitive::DateTime,
        Prim::Instant => manifest::Primitive::Instant,
    }
}

/// A case as the manifest says it.
fn case_of(case: &transport::Case, declared: &Declared) -> manifest::Case {
    match case {
        transport::Case::Declared { declared: key } => {
            let declaration = declared.laid(key);
            manifest::Case::Declared {
                module: declaration.module().to_string(),
                name: declaration.name().to_string(),
            }
        }
        transport::Case::Primitive { prim } => manifest::Case::Primitive {
            name: primitive(*prim),
        },
        transport::Case::Language { case } => manifest::Case::Language {
            name: language_case(*case),
        },
    }
}

fn language_case(case: transport::LanguageCase) -> manifest::LanguageCase {
    match case {
        transport::LanguageCase::Some => manifest::LanguageCase::Some,
        transport::LanguageCase::None => manifest::LanguageCase::None,
        transport::LanguageCase::DivisionByZero => manifest::LanguageCase::DivisionByZero,
        transport::LanguageCase::NotANumber => manifest::LanguageCase::NotANumber,
        transport::LanguageCase::NotADate => manifest::LanguageCase::NotADate,
        transport::LanguageCase::NotATime => manifest::LanguageCase::NotATime,
        transport::LanguageCase::NotWhole => manifest::LanguageCase::NotWhole,
        transport::LanguageCase::NotAFiniteDecimal => manifest::LanguageCase::NotAFiniteDecimal,
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    /// A `Rational` is a case objects tell apart and no host is handed one, so the manifest names
    /// no way for a host to make or read it.
    #[test]
    fn a_rational_is_a_case_and_no_manifest_says_a_host_crosses_it() {
        let crossings = case_crossings();
        assert!(!crossings.iter().any(|it| matches!(
            &it.case,
            manifest::Case::Primitive {
                name: manifest::Primitive::Rational
            }
        )));
        assert!(!crossings.is_empty());
        assert!(HOST_CASES.iter().all(|it| it.case != "Rational"));
        assert!(souther_native_abi::BUILT_IN_CASES.contains(&"Rational"));
    }

    fn module(name: &str, constructions: Vec<manifest::Construction>) -> manifest::Module {
        manifest::Module {
            name: name.to_string(),
            behaviors: Vec::new(),
            constructions,
            injections: Vec::new(),
            values: Vec::new(),
            declarations: Vec::new(),
            lists: Vec::new(),
            functions: Vec::new(),
        }
    }

    fn construction(name: &str, requires: &[(&str, &str)], binds: bool) -> manifest::Construction {
        manifest::Construction {
            name: name.to_string(),
            requires: requires
                .iter()
                .map(|(module, name)| manifest::Required {
                    module: module.to_string(),
                    name: name.to_string(),
                })
                .collect(),
            bind: binds.then(|| manifest::Function {
                name: format!("bind_{name}"),
                takes: Vec::new(),
                answers: None,
            }),
        }
    }

    /// What one object's construction requires, another object constructs: the library is whole.
    #[test]
    fn a_requirement_another_object_constructs_is_constructible() {
        let modules = [
            module(
                "app",
                vec![construction("twice", &[("lib", "looked")], true)],
            ),
            module("lib", vec![construction("looked", &[], true)]),
        ];
        constructs_whole(&modules).expect("lib constructs what app requires");
    }

    /// A requirement reached through a capability is not a symbol, so a library missing what
    /// constructs it would link; it is refused where the objects are put together.
    #[test]
    fn a_requirement_no_object_constructs_is_refused() {
        let modules = [module(
            "app",
            vec![construction("twice", &[("lib", "looked")], true)],
        )];
        let refused = constructs_whole(&modules).expect_err("nothing constructs lib.looked");
        assert!(
            refused.to_string().contains(
                "app.twice requires lib.looked, of which no object linked makes a capability"
            ),
            "{refused}"
        );
    }

    /// A composition is constructed and binds nothing, so what requires it is handed nothing.
    #[test]
    fn a_requirement_constructed_with_no_bind_is_refused() {
        let modules = [
            module(
                "app",
                vec![construction("twice", &[("lib", "looked")], true)],
            ),
            module("lib", vec![construction("looked", &[], false)]),
        ];
        let refused = constructs_whole(&modules).expect_err("lib.looked binds nothing");
        assert!(
            refused
                .to_string()
                .contains("app.twice requires lib.looked, of which no object linked makes"),
            "{refused}"
        );
    }
}
