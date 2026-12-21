//! What an object was built against of another build's declarations, what it offers another build
//! to be built against, and whether the objects of one link agree on both (issue #172).
//!
//! An object built against a module of another build compiled in what that module declared when it
//! was built: the types a behavior takes and answers, whether a host or a body answers it, which
//! side holds its answer to its `ensures`, how a value of a type is laid out from its fields, what
//! a clause that does not hold is answered under. A later build of that module may say otherwise,
//! and its object links all the same: nothing in a symbol says any of it. So each object records,
//! declaration by declaration, what it offers and what it assumed, and a link holds every
//! assumption to what is offered before anything is linked.
//!
//! A projection and not a hash of the module. What is recorded of a declaration is what another
//! object's code is generated from, and nothing else: a body changed, or a clause's condition, is
//! the build that owns it running other code under the same linkage, and is not a reason to rebuild
//! the builds that call it. That is the same line the JVM backend draws with `LinkageAgreement`.
//!
//! What a body copied of another module's declarations — a constant folded in, a helper inlined,
//! the clauses of a type spread into one of its own — is the other half, and is not this backend's
//! to work out: the checker made the copies before the document was written, and records them
//! (`CopyContract`, which the JVM classes are stamped with too). Each is a record here like any
//! other, of what was copied, and holds its form and content, which are compared as the checker
//! wrote them. A copy is held by the same agreement as a call, so the two halves cannot come to be
//! held two ways.
//!
//! Both sides are projected from the document by one function each of the kinds below, from the
//! same transport values lowering reads. Where the document writes a declaration differently for
//! the build that owns it and for a build that reaches it — its clauses carried or only their
//! names, its `ensures` with its rules or only where it is held — the fact is the meaning both
//! readings share, so the two records of one declaration are equal exactly when the code generated
//! against them agrees.
//!
//! What is required is everything the document carries of another build. The document carries a
//! declaration of another build exactly where the program reaches it (`ProgramWriter`), and lowering
//! can read nothing the document does not carry, so no path through lowering reads a declaration
//! that is not recorded here — a new one included. A published value is the one thing of another
//! build a document does not list, and is required as the bodies reach it. A copy one module of
//! this object made of another of its modules is not required: the two are built together and are
//! never of two forms.

use std::collections::{BTreeMap, BTreeSet};

use anyhow::{Result, bail};
use serde::{Deserialize, Serialize};

use crate::index;
use crate::transport::{
    AlternativesForm, BoundaryOutput, Case, Copied, CopiedKind, Declaration, DeclaredBy, Holds,
    Program, Supply, Target, Ty,
};

/// A declaration one object reaches in another: what a record is of.
#[derive(Serialize, Deserialize, Debug, Clone, PartialEq, Eq, PartialOrd, Ord)]
#[serde(tag = "is", rename_all = "lowercase", deny_unknown_fields)]
pub(crate) enum Reached {
    Behavior {
        module: String,
        name: String,
    },
    Declaration {
        module: String,
        name: String,
    },
    Value {
        module: String,
        name: String,
    },
    /// What a copy of a declaration is: not a call into the other object, a body or clauses of it
    /// compiled into this one.
    Copy {
        of: CopiedKind,
        module: String,
        name: String,
    },
}

impl Reached {
    fn module(&self) -> &str {
        match self {
            Reached::Behavior { module, .. }
            | Reached::Declaration { module, .. }
            | Reached::Value { module, .. }
            | Reached::Copy { module, .. } => module,
        }
    }

    fn shown(&self) -> String {
        match self {
            Reached::Behavior { module, name } => format!("the behavior {module}.{name}"),
            Reached::Declaration { module, name } => format!("the type {module}.{name}"),
            Reached::Value { module, name } => format!("the value {module}.{name}"),
            Reached::Copy { of, module, name } => {
                format!("the copy of the {} {module}.{name}", of.spelt())
            }
        }
    }
}

/// What a record says under each label. Compared as a whole and shown label by label.
pub(crate) type Facts = BTreeMap<String, Fact>;

/// One thing a record says: what it is, which two records are compared by, and how a refusal
/// shows it, which they are never compared by.
///
/// Apart because the two ask different things of a representation. What a fact is has to be
/// written alike exactly when it is alike, and what is written for a reader is chosen for the
/// reader: a type spelt as a source spells it, a list joined with commas. One string serving both
/// held two values alike wherever their parts' spellings ran into each other. So what a fact is
/// is the value as the transport writes it, which reads back as the value and so writes no two
/// values alike, or a word of a closed vocabulary.
#[derive(Serialize, Deserialize, Debug, Clone)]
#[serde(deny_unknown_fields)]
pub(crate) struct Fact {
    pub is: serde_json::Value,
    pub shown: String,
}

impl PartialEq for Fact {
    fn eq(&self, other: &Fact) -> bool {
        self.is == other.is
    }
}

impl Eq for Fact {}

impl Fact {
    /// A word of a closed vocabulary, which is what it is and how it is shown at once.
    fn word(word: &str) -> Fact {
        Fact {
            is: serde_json::Value::String(word.to_string()),
            shown: word.to_string(),
        }
    }

    /// `value` as the transport writes it, shown as `shown`.
    fn of(value: &impl Serialize, shown: String) -> Fact {
        Fact {
            is: serde_json::to_value(value).expect("a transport value is JSON"),
            shown,
        }
    }
}

/// What one object offers and assumed, declaration by declaration.
#[derive(Serialize, Deserialize, Debug, Clone, PartialEq, Eq)]
#[serde(try_from = "WrittenContract", into = "WrittenContract")]
pub(crate) struct Contract {
    /// Every module this object holds, whether or not anything of it is reached elsewhere: what
    /// says which object a declaration of it is to be found in.
    pub modules: BTreeSet<String>,
    /// What each declaration of those modules offers another build.
    pub provides: BTreeMap<Reached, Facts>,
    /// What each declaration of another build was when this object was built against it.
    pub requires: BTreeMap<Reached, Facts>,
}

/// A [`Contract`] as an object writes it: a JSON object cannot be keyed by a [`Reached`].
#[derive(Serialize, Deserialize)]
#[serde(deny_unknown_fields)]
struct WrittenContract {
    modules: Vec<String>,
    provides: Vec<Record>,
    requires: Vec<Record>,
}

#[derive(Serialize, Deserialize)]
#[serde(deny_unknown_fields)]
struct Record {
    of: Reached,
    facts: Facts,
}

impl From<Contract> for WrittenContract {
    fn from(contract: Contract) -> Self {
        let records = |map: BTreeMap<Reached, Facts>| {
            map.into_iter()
                .map(|(of, facts)| Record { of, facts })
                .collect()
        };
        WrittenContract {
            modules: contract.modules.into_iter().collect(),
            provides: records(contract.provides),
            requires: records(contract.requires),
        }
    }
}

impl TryFrom<WrittenContract> for Contract {
    type Error = String;

    fn try_from(written: WrittenContract) -> Result<Self, String> {
        let mut modules = BTreeSet::new();
        for module in written.modules {
            if !modules.insert(module.clone()) {
                return Err(format!("the module {module} listed twice"));
            }
        }
        let indexed = |records: Vec<Record>, side: &str| {
            let mut map = BTreeMap::new();
            for Record { of, facts } in records {
                let shown = of.shown();
                index::once(&mut map, of, facts, || format!("{shown} {side} twice"))
                    .map_err(|problem| problem.to_string())?;
            }
            Ok::<_, String>(map)
        };
        let provides = indexed(written.provides, "offered")?;
        let requires = indexed(written.requires, "required")?;
        for of in provides.keys() {
            if !modules.contains(of.module()) {
                return Err(format!(
                    "{} offered by a module it does not hold",
                    of.shown()
                ));
            }
        }
        for of in requires.keys() {
            if modules.contains(of.module()) {
                return Err(format!("{} required of a module it holds", of.shown()));
            }
        }
        Ok(Contract {
            modules,
            provides,
            requires,
        })
    }
}

impl Contract {
    /// What the object built from `program` offers and assumed. `values` is every published value
    /// a body of it reaches, with the type it answers.
    pub(crate) fn of(program: &Program, values: &BTreeMap<(String, String), Ty>) -> Contract {
        let modules: BTreeSet<String> = program.modules.iter().map(|it| it.name.clone()).collect();
        let mut provides = BTreeMap::new();
        let mut requires = BTreeMap::new();
        for target in &program.behaviors {
            let of = Reached::Behavior {
                module: target.module.clone(),
                name: target.name.clone(),
            };
            let side = if modules.contains(&target.module) {
                &mut provides
            } else {
                &mut requires
            };
            index::unique(side, of, behavior(target));
        }
        for declaration in &program.declarations {
            let side = match declaration.by() {
                DeclaredBy::AModule => &mut provides,
                DeclaredBy::OnThePath => &mut requires,
                // In no module of any compilation, and so in no object.
                DeclaredBy::TheLanguage => continue,
            };
            let of = Reached::Declaration {
                module: declaration.module().to_string(),
                name: declaration.name().to_string(),
            };
            index::unique(side, of, data(declaration));
        }
        for module in &program.modules {
            for entry in &module.entries {
                let of = Reached::Value {
                    module: entry.value.module.clone(),
                    name: entry.value.name.clone(),
                };
                index::unique(&mut provides, of, value(entry.body.ty()));
            }
        }
        for ((module, name), ty) in values {
            if modules.contains(module) {
                continue;
            }
            let of = Reached::Value {
                module: module.clone(),
                name: name.clone(),
            };
            index::unique(&mut requires, of, value(ty));
        }
        for module in &program.modules {
            for offer in &module.copies.provides {
                index::unique(&mut provides, copy_of(offer), copy(offer));
            }
            for made in &module.copies.requires {
                // A copy of a module this object holds is of it as it offers it, and one of another
                // build's that two modules made is one copy: both held when the document was read
                // (`Coherent`), so neither is a statement left unheld by being passed over here.
                if !modules.contains(&made.module) && !requires.contains_key(&copy_of(made)) {
                    index::unique(&mut requires, copy_of(made), copy(made));
                }
            }
        }
        Contract {
            modules,
            provides,
            requires,
        }
    }
}

fn facts<const N: usize>(said: [(&str, Fact); N]) -> Facts {
    said.into_iter()
        .map(|(label, fact)| (label.to_string(), fact))
        .collect()
}

/// What a call into a behavior, and a capability of it, is generated from.
///
/// Who supplies its answer and in what form ([`Target::supplied`]), and not how a call reaches it:
/// a body here and a body another build implements are one supply, and whether a caller reaches it
/// through a symbol or a capability is this compiler's to decide from that. A body and a composition
/// are not: a host makes a capability of a body and of no composition. The names its parameters are
/// given are not here: nothing generated elsewhere reads them.
fn behavior(target: &Target) -> Facts {
    let supplied = match target.supplied() {
        Supply::Body => "a body",
        Supply::Composition => "a composition",
        Supply::Host => "a host",
        Supply::Nobody => "nobody",
    };
    let held = match target.ensures.held_by() {
        Some(Holds::WhoCalls) => "who calls",
        Some(Holds::WhatAnswers) => "what answers",
        None => "nothing",
    };
    let takes = target.takes();
    let requires: Vec<(&str, &str)> = target
        .requirements
        .iter()
        .map(|it| (it.module.as_str(), it.name.as_str()))
        .collect();
    let mut said = facts([
        ("supplied", Fact::word(supplied)),
        ("takes", Fact::of(&takes, listed(takes.iter().map(written)))),
        (
            "answers",
            Fact::of(&target.answers(), written(&target.answers())),
        ),
        ("answer held by", Fact::word(held)),
        (
            "requires",
            Fact::of(
                &requires,
                listed(target.requirements.iter().map(|it| it.declared())),
            ),
        ),
    ]);
    if let BoundaryOutput::Cases { cases, form, .. } = &target.output {
        said.extend(facts([
            (
                "answers as",
                Fact::of(cases, listed(cases.iter().map(case))),
            ),
            ("answer's form", Fact::of(form, alternatives(form))),
        ]));
    }
    said
}

/// What a value of a type is laid out, built, read and told apart by.
///
/// A field's name and type in the order the fields are laid out, and not the number a clause
/// reads it under, which is the declaring build's own. A clause's name and place, and not its
/// condition, which the declaring build runs: which of its clauses did not hold is what a
/// construction elsewhere is answered, and is matched by place.
fn data(declaration: &Declaration) -> Facts {
    let fields = || {
        let laid: Vec<(&str, Ty)> = declaration
            .fields()
            .iter()
            .map(|field| (field.name.as_str(), field.codec.ty()))
            .collect();
        Fact::of(
            &laid,
            listed(
                laid.iter()
                    .map(|(name, ty)| format!("{name}: {}", written(ty))),
            ),
        )
    };
    let clauses = || {
        let names = declaration.clause_names();
        Fact::of(
            &names,
            listed(
                names
                    .iter()
                    .map(|name| name.unwrap_or("an unnamed clause").to_string()),
            ),
        )
    };
    match declaration {
        Declaration::Product { .. } => facts([
            ("is", Fact::word("a product")),
            ("fields", fields()),
            ("clauses", clauses()),
        ]),
        Declaration::Newtype { .. } => facts([
            ("is", Fact::word("a newtype")),
            ("fields", fields()),
            ("clauses", clauses()),
        ]),
        Declaration::Unit { .. } => facts([("is", Fact::word("a unit"))]),
        Declaration::Sum { cases, form, .. } => facts([
            ("is", Fact::word("a sum")),
            ("cases", Fact::of(cases, listed(cases.iter().map(case)))),
            ("form", Fact::of(form, alternatives(form))),
        ]),
    }
}

fn copy_of(copied: &Copied) -> Reached {
    Reached::Copy {
        of: copied.kind,
        module: copied.module.clone(),
        name: copied.name.clone(),
    }
}

/// What a copy is, as the checker wrote it.
fn copy(copied: &Copied) -> Facts {
    facts([
        ("form", Fact::of(&copied.form, copied.form.clone())),
        ("content", Fact::of(&copied.content, copied.content.clone())),
    ])
}

/// What a call reading a published value is generated from: the value's entry takes nothing, so
/// it is what the entry answers.
fn value(answers: &Ty) -> Facts {
    facts([("answers", Fact::of(answers, written(answers)))])
}

fn listed(each: impl Iterator<Item = String>) -> String {
    format!("({})", each.collect::<Vec<_>>().join(", "))
}

fn alternatives(form: &AlternativesForm) -> String {
    match form {
        AlternativesForm::Enumeration => "enumeration".to_string(),
        AlternativesForm::Discriminated { tag, contents } => {
            format!("discriminated by {tag}, contents under {contents}")
        }
    }
}

fn case(case: &Case) -> String {
    match case {
        Case::Declared { declared } => declared.clone(),
        Case::Primitive { prim } => prim.spelt().to_string(),
        Case::Language { case } => format!("the language's {}", case.spelt()),
    }
}

/// A type as a refusal shows it. What it is is its transport form ([`Fact::of`]); this is for a
/// reader, and is not [`Ty::spelt`] only because that writes a tuple as the number of its members.
fn written(ty: &Ty) -> String {
    match ty {
        Ty::Prim { prim } => prim.spelt().to_string(),
        Ty::Ref { named } => case(named),
        Ty::Union { union } => format!(
            "Union({})",
            union.iter().map(case).collect::<Vec<_>>().join(" | ")
        ),
        Ty::Option { option } => format!("Option({})", written(option)),
        Ty::Tuple { tuple } => format!("Tuple{}", listed(tuple.iter().map(written))),
        Ty::Fn { fn_ } => format!(
            "Fn({} -> {})",
            listed(fn_.takes.iter().map(written)),
            written(&fn_.answers)
        ),
        Ty::List { list } => format!("List({})", written(list)),
        Ty::Set { set } => format!("Set({})", written(set)),
        Ty::Map { map } => format!("Map({}, {})", written(&map.key), written(&map.value)),
        Ty::Var { var } => format!("Var({var})"),
        Ty::Nothing { .. } => "Nothing".to_string(),
        Ty::Never { .. } => "Never".to_string(),
    }
}

/// One object of a link: what it is called, for a refusal to say which, and what it carries.
pub(crate) struct Linked<'a> {
    pub named: &'a str,
    pub contract: &'a Contract,
}

/// Holds every module to one object, and every object's assumptions to what the object holding
/// each module offers.
///
/// A module is declared by one build, so one in two objects is two builds of it, or one object
/// handed over twice, and either would be a link of two definitions. Held here and not only of
/// what a host is shown: a module that publishes nothing is still in its object.
///
/// Every object alike: the one this build wrote and each one handed over with it. One handed over
/// is as much built against a third as this build is, and a link of the two is one program.
/// Refuses with every disagreement found, object by object.
pub(crate) fn agree(objects: &[Linked]) -> Result<()> {
    let mut holding: BTreeMap<&str, &Linked> = BTreeMap::new();
    for object in objects {
        for module in &object.contract.modules {
            if let Some(first) = holding.get(module.as_str()) {
                bail!(
                    "the module {module} is carried by two of the objects linked, {} and {}",
                    first.named,
                    object.named
                );
            }
            index::unique(&mut holding, module.as_str(), object);
        }
    }
    let mut refusals = Vec::new();
    for object in objects {
        for (of, assumed) in &object.contract.requires {
            let module = of.module();
            let Some(holder) = holding.get(module) else {
                refusals.push(format!(
                    "{} was built against {}, and no object linked holds the module {module}",
                    object.named,
                    of.shown()
                ));
                continue;
            };
            let Some(offered) = holder.contract.provides.get(of) else {
                refusals.push(format!(
                    "{} was built against {}, which {} does not offer",
                    object.named,
                    of.shown(),
                    holder.named
                ));
                continue;
            };
            if offered != assumed {
                let mut moved = String::new();
                let labels: BTreeSet<&String> = assumed.keys().chain(offered.keys()).collect();
                for label in labels {
                    let was = assumed.get(label);
                    let is = offered.get(label);
                    if was != is {
                        moved.push_str(&moved_fact(label, was, is, assumed));
                    }
                }
                refusals.push(format!(
                    "{} was built against another form of {} than {} offers:{moved}",
                    object.named,
                    of.shown(),
                    holder.named
                ));
            }
        }
    }
    if !refusals.is_empty() {
        bail!(
            "{}\nRebuild each object named against the modules the objects linked with it were \
             built from.",
            refusals.join("\n")
        );
    }
    Ok(())
}

/// One fact that is not the same in two records, as a refusal shows it.
///
/// A copy's content is shown where the copy is a constant, which is the constant as a source writes
/// it; any other copy is a closed body or clauses in the checker's own encoding, which says nothing
/// a reader can hold against a source, so what is said is that the copy is another. The rule the
/// JVM backend reports a copy by (`CopyAgreement`).
fn moved_fact(label: &str, was: Option<&Fact>, is: Option<&Fact>, record: &Facts) -> String {
    if let (Some(_), Some(_), Some(form)) = (was, is, record.get("form"))
        && label == "content"
        && form.shown != "constant"
    {
        return format!(
            "\n    content: the {} copied is not the one offered",
            form.shown
        );
    }
    let shown = |fact: Option<&Fact>| fact.map_or("nothing", |it| it.shown.as_str()).to_string();
    format!(
        "\n    {label}: built against {}, offered {}",
        shown(was),
        shown(is)
    )
}

#[cfg(test)]
mod tests {
    use super::*;

    fn contract(
        modules: &[&str],
        provides: &[(Reached, Facts)],
        requires: &[(Reached, Facts)],
    ) -> Contract {
        Contract {
            modules: modules.iter().map(|it| it.to_string()).collect(),
            provides: provides.iter().cloned().collect(),
            requires: requires.iter().cloned().collect(),
        }
    }

    fn lookup() -> Reached {
        Reached::Behavior {
            module: "lib.lookup".to_string(),
            name: "lookup".to_string(),
        }
    }

    fn held(by: &str) -> Facts {
        facts([("answer held by", Fact::word(by))])
    }

    #[test]
    fn an_assumption_offered_as_it_was_links() {
        let lib = contract(&["lib.lookup"], &[(lookup(), held("nothing"))], &[]);
        let app = contract(&["app.service"], &[], &[(lookup(), held("nothing"))]);
        agree(&[
            Linked {
                named: "app.o",
                contract: &app,
            },
            Linked {
                named: "lib.o",
                contract: &lib,
            },
        ])
        .expect("the two agree");
    }

    #[test]
    fn an_assumption_offered_otherwise_is_refused_with_the_fact_that_moved() {
        let lib = contract(&["lib.lookup"], &[(lookup(), held("who calls"))], &[]);
        let app = contract(&["app.service"], &[], &[(lookup(), held("nothing"))]);
        let refused = agree(&[
            Linked {
                named: "app.o",
                contract: &app,
            },
            Linked {
                named: "lib.o",
                contract: &lib,
            },
        ])
        .expect_err("app.o assumed no check");
        let said = refused.to_string();
        assert!(
            said.contains("app.o was built against another form of the behavior lib.lookup.lookup than lib.o offers")
                && said.contains("answer held by: built against nothing, offered who calls"),
            "{said}"
        );
    }

    #[test]
    fn a_module_no_object_holds_is_refused() {
        let app = contract(&["app.service"], &[], &[(lookup(), held("nothing"))]);
        let refused = agree(&[Linked {
            named: "app.o",
            contract: &app,
        }])
        .expect_err("nothing holds lib.lookup");
        assert!(
            refused
                .to_string()
                .contains("no object linked holds the module lib.lookup"),
            "{refused}"
        );
    }

    #[test]
    fn a_declaration_its_module_no_longer_offers_is_refused() {
        let lib = contract(&["lib.lookup"], &[], &[]);
        let app = contract(&["app.service"], &[], &[(lookup(), held("nothing"))]);
        let refused = agree(&[
            Linked {
                named: "app.o",
                contract: &app,
            },
            Linked {
                named: "lib.o",
                contract: &lib,
            },
        ])
        .expect_err("lib.o no longer declares lookup");
        assert!(
            refused.to_string().contains("which lib.o does not offer"),
            "{refused}"
        );
    }

    #[test]
    fn a_module_two_objects_hold_is_refused() {
        let one = contract(&["lib.lookup"], &[], &[]);
        let two = contract(&["lib.lookup"], &[], &[]);
        let refused = agree(&[
            Linked {
                named: "one.o",
                contract: &one,
            },
            Linked {
                named: "two.o",
                contract: &two,
            },
        ])
        .expect_err("two objects hold lib.lookup");
        assert!(
            refused
                .to_string()
                .contains("carried by two of the objects linked, one.o and two.o"),
            "{refused}"
        );
    }

    #[test]
    fn an_object_handed_over_is_held_as_much_as_the_one_built() {
        let third = Reached::Declaration {
            module: "lib.base".to_string(),
            name: "Id".to_string(),
        };
        let base = contract(
            &["lib.base"],
            &[(third.clone(), facts([("is", Fact::word("a unit"))]))],
            &[],
        );
        let middle = contract(
            &["lib.lookup"],
            &[],
            &[(third, facts([("is", Fact::word("a product"))]))],
        );
        let app = contract(&["app.service"], &[], &[]);
        let refused = agree(&[
            Linked {
                named: "app.o",
                contract: &app,
            },
            Linked {
                named: "lookup.o",
                contract: &middle,
            },
            Linked {
                named: "base.o",
                contract: &base,
            },
        ])
        .expect_err("lookup.o was built against another lib.base");
        assert!(
            refused
                .to_string()
                .contains("lookup.o was built against another form of the type lib.base.Id"),
            "{refused}"
        );
    }

    #[test]
    fn a_contract_reads_back_as_it_was_written() {
        let contract = contract(
            &["app.service"],
            &[(
                Reached::Value {
                    module: "app.service".to_string(),
                    name: "limit".to_string(),
                },
                facts([("answers", Fact::word("Int"))]),
            )],
            &[(lookup(), held("who calls"))],
        );
        let written = serde_json::to_string(&contract).expect("a contract is JSON");
        let read: Contract = serde_json::from_str(&written).expect("and reads back");
        assert_eq!(read, contract);
    }

    #[test]
    fn a_requirement_of_a_module_the_object_holds_is_refused_as_read() {
        let written = r#"{"modules":["lib.lookup"],"provides":[],"requires":[{"of":{"is":"behavior","module":"lib.lookup","name":"lookup"},"facts":{}}]}"#;
        let refused = serde_json::from_str::<Contract>(written).expect_err("its own module");
        assert!(
            refused
                .to_string()
                .contains("required of a module it holds"),
            "{refused}"
        );
    }

    #[test]
    fn types_written_alike_are_the_same_type() {
        let int = || Ty::Prim {
            prim: crate::transport::Prim::Int,
        };
        let string = || Ty::Prim {
            prim: crate::transport::Prim::String,
        };
        let pair = |a: Ty, b: Ty| Ty::Tuple { tuple: vec![a, b] };
        assert_ne!(
            written(&pair(int(), string())),
            written(&pair(string(), int()))
        );
        assert_ne!(
            written(&Ty::List {
                list: Box::new(int())
            }),
            written(&Ty::Set {
                set: Box::new(int())
            })
        );
    }

    /// What the object of the one module `module` offers and assumed, read off a document of
    /// `declarations`, `behaviors` and `copies` alone.
    fn projected(module: &str, declarations: &str, behaviors: &str, copies: &str) -> Contract {
        let document = format!(
            r#"{{"transport":{},"declarations":[{declarations}],"behaviors":[{behaviors}],"modules":[{{"name":"{module}","publishes":[],"helpers":[],"values":[],"entries":[],"definitions":[],"examples":[],"unreproducible":[],"copies":{copies}}}]}}"#,
            crate::transport::TRANSPORT_VERSION
        );
        let program = Program::read(&document).expect("the document reads");
        Contract::of(&program, &BTreeMap::new())
    }

    const NO_COPIES: &str = r#"{"provides":[],"requires":[]}"#;

    /// `lib.Customer` with `fields`, as its own build and as a build reaching it write it.
    fn customer(by: &str, fields: &[(&str, &str)]) -> String {
        let fields: Vec<String> = fields
            .iter()
            .enumerate()
            .map(|(at, (name, scalar))| {
                format!(
                    r#"{{"name":"{name}","binding":{at},"codec":{{"is":"scalar","scalar":"{scalar}"}}}}"#
                )
            })
            .collect();
        let clauses = if by == "amodule" {
            r#""invariants":[]"#
        } else {
            r#""headers":[]"#
        };
        format!(
            r#"{{"module":"lib","name":"Customer","by":"{by}","is":"product","fields":[{}],{clauses}}}"#,
            fields.join(",")
        )
    }

    /// `lib.lookup`, taking `parameter` and answering what `ensures` says of it.
    fn lookup_target(is: &str, parameter: &str, ensures: &str) -> String {
        format!(
            r#"{{"module":"lib","name":"lookup","is":"{is}","parameters":{{"named":[{{"name":"{parameter}","input":{{"is":"scalar","scalar":"INT"}}}}]}},"output":{{"is":"scalar","scalar":"INT"}},"ensures":{ensures},"requirements":[]}}"#
        )
    }

    /// What `lib.o` offers, held against what `app.o` was built against.
    fn holding(lib: Contract, app: Contract) -> Result<()> {
        agree(&[
            Linked {
                named: "app.o",
                contract: &app,
            },
            Linked {
                named: "lib.o",
                contract: &lib,
            },
        ])
    }

    #[test]
    fn a_type_read_by_its_own_build_and_by_another_agrees() {
        let fields = [("id", "INT"), ("name", "STRING")];
        let lib = projected("lib", &customer("amodule", &fields), "", NO_COPIES);
        let app = projected("app", &customer("onthepath", &fields), "", NO_COPIES);
        holding(lib, app).expect("one declaration, read from its two sides");
    }

    #[test]
    fn a_type_whose_fields_moved_is_refused() {
        let lib = projected(
            "lib",
            &customer("amodule", &[("name", "STRING"), ("id", "INT")]),
            "",
            NO_COPIES,
        );
        let app = projected(
            "app",
            &customer("onthepath", &[("id", "INT"), ("name", "STRING")]),
            "",
            NO_COPIES,
        );
        let refused = holding(lib, app).expect_err("the fields moved");
        assert!(
            refused.to_string().contains(
                "fields: built against (id: Int, name: String), offered (name: String, id: Int)"
            ),
            "{refused}"
        );
    }

    #[test]
    fn a_sum_given_another_case_is_refused() {
        let sum = |by: &str, cases: &str| {
            format!(
                r#"{{"module":"lib","name":"Shape","by":"{by}","is":"sum","cases":[{cases}],"form":{{"is":"enumeration"}}}}"#
            )
        };
        let round = r#"{"is":"primitive","prim":"INT"}"#;
        let flat = r#"{"is":"primitive","prim":"STRING"}"#;
        let lib = projected(
            "lib",
            &sum("amodule", &format!("{round},{flat}")),
            "",
            NO_COPIES,
        );
        let app = projected("app", &sum("onthepath", round), "", NO_COPIES);
        let refused = holding(lib, app).expect_err("a case was added");
        assert!(
            refused
                .to_string()
                .contains("cases: built against (Int), offered (Int, String)"),
            "{refused}"
        );
    }

    /// Where an answer is held, as its own build and another write it, and not what holds it or
    /// what the parameter is called.
    #[test]
    fn a_behavior_agrees_by_where_its_answer_is_held_and_not_by_names() {
        let callee = r#"{"at":"callee","contract":{"parameters":["n"],"rules":[]}}"#;
        let lib = projected("lib", "", &lookup_target("body", "n", callee), NO_COPIES);
        let app = projected(
            "app",
            "",
            &lookup_target("elsewhere", "m", r#"{"at":"callee-elsewhere"}"#),
            NO_COPIES,
        );
        holding(lib, app).expect("held at the callee on both sides");
    }

    #[test]
    fn a_behavior_whose_answer_came_to_be_held_by_its_caller_is_refused() {
        let crossing = r#"{"at":"crossing","contract":{"parameters":["n"],"rules":[]}}"#;
        let lib = projected(
            "lib",
            "",
            &lookup_target("injected", "n", crossing),
            NO_COPIES,
        );
        let app = projected(
            "app",
            "",
            &lookup_target("injected", "n", r#"{"at":"none"}"#),
            NO_COPIES,
        );
        let refused = holding(lib, app).expect_err("the caller holds nothing");
        assert!(
            refused
                .to_string()
                .contains("answer held by: built against nothing, offered who calls"),
            "{refused}"
        );
    }

    #[test]
    fn a_copy_of_another_content_is_refused() {
        let constant = |content: &str| {
            format!(
                r#"{{"kind":"value","module":"lib","name":"limit","form":"constant","content":"{content}"}}"#
            )
        };
        let lib = projected(
            "lib",
            "",
            "",
            &format!(r#"{{"provides":[{}],"requires":[]}}"#, constant("50")),
        );
        let app = projected(
            "app",
            "",
            "",
            &format!(r#"{{"provides":[],"requires":[{}]}}"#, constant("100")),
        );
        let refused = holding(lib, app).expect_err("the constant moved");
        assert!(
            refused.to_string().contains(
                "another form of the copy of the value lib.limit than lib.o offers:\n    content: built against 100, offered 50"
            ),
            "{refused}"
        );
    }

    #[test]
    fn a_copy_that_is_not_a_constant_is_shown_by_its_form() {
        let helper = |content: &str| {
            format!(
                r#"{{"kind":"helper","module":"lib","name":"doubled","form":"closed helper","content":"{content}"}}"#
            )
        };
        let lib = projected(
            "lib",
            "",
            "",
            &format!(r#"{{"provides":[{}],"requires":[]}}"#, helper("3:mul")),
        );
        let app = projected(
            "app",
            "",
            "",
            &format!(r#"{{"provides":[],"requires":[{}]}}"#, helper("3:add")),
        );
        let refused = holding(lib, app).expect_err("the helper moved");
        assert!(
            refused
                .to_string()
                .contains("content: the closed helper copied is not the one offered"),
            "{refused}"
        );
    }

    /// A composition takes no parameter names, which is how a build reaching it tells it from a
    /// body; a host makes a capability of a body and of no composition, so the two are two supplies.
    #[test]
    fn a_body_rebuilt_as_a_composition_is_refused() {
        let composed = r#"{"module":"lib","name":"lookup","is":"composed","parameters":{"positional":[{"is":"scalar","scalar":"INT"}]},"output":{"is":"scalar","scalar":"INT"},"ensures":{"at":"none"},"requirements":[]}"#;
        let lib = projected("lib", "", composed, NO_COPIES);
        let app = projected(
            "app",
            "",
            &lookup_target("elsewhere", "n", r#"{"at":"none"}"#),
            NO_COPIES,
        );
        let refused = holding(lib, app).expect_err("a capability of a body was assumed");
        assert!(
            refused
                .to_string()
                .contains("supplied: built against a body, offered a composition"),
            "{refused}"
        );
    }

    /// Two forms whose parts, joined for a reader, read alike, are two forms.
    #[test]
    fn what_a_fact_is_is_not_how_it_is_shown() {
        let one = AlternativesForm::Discriminated {
            tag: "a".to_string(),
            contents: "b, contents under c".to_string(),
        };
        let two = AlternativesForm::Discriminated {
            tag: "a, contents under b".to_string(),
            contents: "c".to_string(),
        };
        assert_eq!(alternatives(&one), alternatives(&two));
        assert_ne!(
            Fact::of(&one, alternatives(&one)),
            Fact::of(&two, alternatives(&two))
        );
    }

    /// What a type is reads back as the type, so no two types are written alike.
    #[test]
    fn every_kind_of_type_reads_back_from_what_it_is() {
        let types = r#"[{"prim":"INT"},{"ref":{"is":"declared","declared":"m.A"}},
            {"ref":{"is":"language","case":"SOME"}},{"union":[{"is":"primitive","prim":"INT"},{"is":"declared","declared":"m.A"}]},
            {"option":{"prim":"STRING"}},{"tuple":[{"prim":"INT"},{"prim":"BOOL"}]},
            {"fn":{"takes":[{"prim":"INT"}],"answers":{"prim":"INT"}}},{"list":{"prim":"INT"}},
            {"set":{"prim":"INT"}},{"map":{"key":{"prim":"STRING"},"value":{"prim":"INT"}}},
            {"var":0},{"nothing":{}},{"never":{}}]"#;
        let read: Vec<Ty> = serde_json::from_str(types).expect("every kind of type");
        for ty in &read {
            let is = Fact::of(ty, written(ty)).is;
            let back: Ty = serde_json::from_value(is).expect("what a type is reads back");
            assert_eq!(&back, ty);
        }
    }
}
