//! What a generated crate can call of this crate is what the protocol it states says it is.
//!
//! A generated crate asserts [`PROTOCOL`] at its build and asks for this crate by a caret
//! requirement, so a release that changes what it calls and keeps the number builds against a crate
//! written for the other and fails, or calls what is not there, in a host's build. So the public
//! surface is recorded under the protocol that has it, `protocol/<n>.txt`, and the surface this
//! source has is held to the record of [`PROTOCOL`]. A change to it fails here until the protocol
//! moves and the new surface is recorded under the new number; the records before it stay as they
//! were.
//!
//! The record is a detector of change, read off the source's syntax, and says only what the syntax
//! says: every item `lib.rs` declares public or re-exports, as its module declares it, with every
//! attribute but a doc comment, a lint level and an inline hint (so `cfg` and `cfg_attr` too); its
//! public fields and that it has others; and every `impl` of one of those types or traits in any
//! module of the crate. What the compiler alone settles is not here and is held to the compiler
//! instead: which types cross threads and how a run's lifetime relates its values, by
//! `tests/lifetimes`, and that a crate generated for this protocol builds against this one, by the
//! generator's tests, which build every host they run. So a change to a private field that moves
//! an auto trait or a variance is caught there and not here.
//!
//! What the listing cannot read it refuses rather than passing over: a name re-exported that its
//! module does not declare where the listing looks, a module placed with `#[path]`, and a macro
//! that writes `pub`.

use proc_macro2::{TokenStream, TokenTree};
use quote::ToTokens;
use souther_binding_runtime::PROTOCOL;
use std::collections::{BTreeMap, BTreeSet};
use std::fs;
use std::path::{Path, PathBuf};
use syn::{
    Attribute, Fields, ImplItem, Item, ItemImpl, TraitItem, UseTree, Visibility, WherePredicate,
    punctuated::Punctuated, token::Comma,
};

fn crate_dir() -> PathBuf {
    PathBuf::from(env!("CARGO_MANIFEST_DIR"))
}

fn parsed(file: &Path) -> syn::File {
    let text = fs::read_to_string(file).unwrap_or_else(|e| panic!("{file:?}: {e}"));
    syn::parse_file(&text).unwrap_or_else(|e| panic!("{file:?}: {e}"))
}

fn text(tokens: &impl ToTokens) -> String {
    tokens.to_token_stream().to_string()
}

/// The attributes that say nothing a caller compiles against: a doc comment, a lint level and an
/// inline hint. Every other one is listed, `cfg` and `cfg_attr` among them, so an attribute the
/// listing does not know is taken as part of the surface rather than passed over.
const UNSAID: &[&str] = &["doc", "allow", "expect", "warn", "deny", "inline"];

fn kept(attr: &Attribute) -> bool {
    !UNSAID.iter().any(|it| attr.path().is_ident(it))
}

/// The attributes of `attrs` that are part of the surface, each followed by a space.
fn said(attrs: &[Attribute]) -> String {
    attrs
        .iter()
        .filter(|it| kept(it))
        .map(|it| text(it) + " ")
        .collect()
}

/// Whether `attrs` hold `#[cfg(test)]`, which builds only into this crate's own tests.
fn is_test(attrs: &[Attribute]) -> bool {
    attrs
        .iter()
        .any(|it| it.path().is_ident("cfg") && text(&it.meta) == "cfg (test)")
}

fn where_clause(predicates: Option<&Punctuated<WherePredicate, Comma>>) -> String {
    match predicates {
        Some(it) if !it.is_empty() => format!(" where {}", text(it)),
        _ => String::new(),
    }
}

/// What `lib.rs` re-exports, by name, from the module it names; and the lines of what it declares
/// or re-exports from beyond the crate itself.
fn exported(lib: &syn::File) -> (BTreeMap<String, String>, BTreeSet<String>) {
    let mut names = BTreeMap::new();
    let mut lines = BTreeSet::new();
    for item in &lib.items {
        match item {
            Item::Use(it) if matches!(it.vis, Visibility::Public(_)) => match &it.tree {
                UseTree::Path(path) => {
                    let module = path.ident.to_string();
                    let mut named = |tree: &UseTree| match tree {
                        UseTree::Name(name) => {
                            names.insert(name.ident.to_string(), module.clone());
                        }
                        other => panic!(
                            "lib.rs re-exports {} as the listing reads no re-export",
                            text(other)
                        ),
                    };
                    match &*path.tree {
                        UseTree::Group(group) => group.items.iter().for_each(&mut named),
                        other => named(other),
                    }
                }
                UseTree::Name(name) => {
                    lines.insert(format!("pub use {}", name.ident));
                }
                other => panic!(
                    "lib.rs re-exports {} as the listing reads no re-export",
                    text(other)
                ),
            },
            Item::Mod(it) if !matches!(it.vis, Visibility::Inherited) => {
                panic!(
                    "lib.rs declares module {} public, which the listing does not walk",
                    it.ident
                )
            }
            other => {
                lines.extend(declared(other, "crate"));
            }
        }
    }
    (names, lines)
}

/// Each dependency's line in `Cargo.toml`, as `dependency <line>`: a type of one is in the surface
/// wherever a public item names it, and raoh is re-exported whole, so what a generated crate
/// reaches through one moves with its requirement.
fn dependencies() -> Vec<String> {
    let manifest = fs::read_to_string(crate_dir().join("Cargo.toml")).unwrap();
    manifest
        .lines()
        .skip_while(|line| line.trim() != "[dependencies]")
        .skip(1)
        .take_while(|line| !line.starts_with('['))
        .filter(|line| !line.trim().is_empty() && !line.trim_start().starts_with('#'))
        .map(|line| format!("dependency {line}"))
        .collect()
}

/// The name a top-level item declares, if it declares one.
fn name(item: &Item) -> Option<String> {
    Some(
        match item {
            Item::Const(it) => &it.ident,
            Item::Enum(it) => &it.ident,
            Item::Fn(it) => &it.sig.ident,
            Item::Static(it) => &it.ident,
            Item::Struct(it) => &it.ident,
            Item::Trait(it) => &it.ident,
            Item::Type(it) => &it.ident,
            Item::Union(it) => &it.ident,
            _ => return None,
        }
        .to_string(),
    )
}

/// The lines of a public item, each prefixed with `at` and its name, or none where it is not public.
fn declared(item: &Item, at: &str) -> Vec<String> {
    let Some(name) = name(item) else {
        return vec![];
    };
    let of = format!("{at}::{name}");
    match item {
        Item::Const(it) if matches!(it.vis, Visibility::Public(_)) => {
            let mut it = it.clone();
            it.attrs.retain(kept);
            vec![format!("{of} = {}", text(&it))]
        }
        Item::Static(it) if matches!(it.vis, Visibility::Public(_)) => {
            let mut it = it.clone();
            it.attrs.retain(kept);
            vec![format!("{of} = {}", text(&it))]
        }
        Item::Type(it) if matches!(it.vis, Visibility::Public(_)) => {
            let mut it = it.clone();
            it.attrs.retain(kept);
            vec![format!("{of} = {}", text(&it))]
        }
        Item::Fn(it) if matches!(it.vis, Visibility::Public(_)) => {
            vec![format!("{of} = {}{}", said(&it.attrs), text(&it.sig))]
        }
        Item::Struct(it) if matches!(it.vis, Visibility::Public(_)) => {
            let mut lines = vec![format!(
                "{of} = {}struct {}{}",
                said(&it.attrs),
                text(&it.generics),
                where_clause(it.generics.where_clause.as_ref().map(|it| &it.predicates))
            )];
            let mut own = false;
            let fields: Vec<_> = match &it.fields {
                Fields::Named(named) => named.named.iter().collect(),
                Fields::Unnamed(unnamed) => unnamed.unnamed.iter().collect(),
                Fields::Unit => vec![],
            };
            if matches!(it.fields, Fields::Unit) {
                lines.push(format!("{of} is a unit"));
            }
            for (at, field) in fields.iter().enumerate() {
                let field_name = field
                    .ident
                    .as_ref()
                    .map_or_else(|| at.to_string(), ToString::to_string);
                if matches!(field.vis, Visibility::Public(_)) {
                    lines.push(format!("{of}.{field_name}: {}", text(&field.ty)));
                } else {
                    own = true;
                }
            }
            if own {
                lines.push(format!("{of} has fields of its own"));
            }
            lines
        }
        Item::Enum(it) if matches!(it.vis, Visibility::Public(_)) => {
            let mut lines = vec![format!(
                "{of} = {}enum {}{}",
                said(&it.attrs),
                text(&it.generics),
                where_clause(it.generics.where_clause.as_ref().map(|it| &it.predicates))
            )];
            for variant in &it.variants {
                let mut variant = variant.clone();
                variant.attrs.retain(kept);
                for field in variant.fields.iter_mut() {
                    field.attrs.retain(kept);
                }
                lines.push(format!("{of}::{}", text(&variant)));
            }
            lines
        }
        Item::Trait(it) if matches!(it.vis, Visibility::Public(_)) => {
            let mut lines = vec![format!(
                "{of} = {}{}trait {}: {}{}",
                said(&it.attrs),
                if it.unsafety.is_some() { "unsafe " } else { "" },
                text(&it.generics),
                text(&it.supertraits),
                where_clause(it.generics.where_clause.as_ref().map(|it| &it.predicates))
            )];
            for item in &it.items {
                lines.push(match item {
                    TraitItem::Fn(f) => format!(
                        "{of}::{}{}",
                        text(&f.sig),
                        if f.default.is_some() {
                            " with a default"
                        } else {
                            ""
                        }
                    ),
                    TraitItem::Const(c) => {
                        let mut c = c.clone();
                        c.attrs.retain(kept);
                        format!("{of}::{}", text(&c))
                    }
                    TraitItem::Type(t) => {
                        let mut t = t.clone();
                        t.attrs.retain(kept);
                        format!("{of}::{}", text(&t))
                    }
                    other => panic!(
                        "{of} holds {}, which the listing does not read",
                        text(other)
                    ),
                });
            }
            lines
        }
        Item::Union(it) if matches!(it.vis, Visibility::Public(_)) => {
            panic!("{of} is a public union, which the listing does not read")
        }
        _ => vec![],
    }
}

/// Every identifier `tokens` hold, inside the groups they nest as well.
fn idents(tokens: TokenStream, into: &mut BTreeSet<String>) {
    for token in tokens {
        match token {
            TokenTree::Ident(it) => {
                into.insert(it.to_string());
            }
            TokenTree::Group(it) => idents(it.stream(), into),
            _ => {}
        }
    }
}

/// The types and traits the crate declares and does not export: what a caller cannot name.
fn hidden(
    every_module: &BTreeMap<String, Vec<Item>>,
    names: &BTreeMap<String, String>,
) -> BTreeSet<String> {
    every_module
        .values()
        .flatten()
        .filter_map(|item| match item {
            Item::Enum(_) | Item::Struct(_) | Item::Trait(_) | Item::Type(_) | Item::Union(_) => {
                name(item)
            }
            _ => None,
        })
        .filter(|it| !names.contains_key(it))
        .collect()
}

/// The lines of `it` where a caller can reach it: its header, and what it makes public, which for
/// an impl of a trait is all of it. A caller reaches every impl whose type and trait name nothing
/// the crate keeps to itself, wherever in the crate it is written: one of a public type, one of a
/// public trait, and one of a trait of another crate for a type of another crate that names a
/// public type, as `From<Date> for i64` does.
fn implemented(it: &ItemImpl, hidden: &BTreeSet<String>) -> Vec<String> {
    let mut named = BTreeSet::new();
    idents(it.self_ty.to_token_stream(), &mut named);
    if let Some((path, _)) = &it.trait_ {
        idents(path.to_token_stream(), &mut named);
    }
    if !named.is_disjoint(hidden) {
        return vec![];
    }
    let generics = text(&it.generics);
    let header = format!(
        "{}{}impl{} {}{}{}",
        said(&it.attrs),
        if it.unsafety.is_some() { "unsafe " } else { "" },
        if generics.is_empty() {
            generics
        } else {
            format!(" {generics}")
        },
        it.trait_
            .as_ref()
            .map_or_else(String::new, |(path, _)| format!("{} for ", text(path))),
        text(&it.self_ty),
        where_clause(it.generics.where_clause.as_ref().map(|it| &it.predicates))
    );
    let mut lines = vec![header.clone()];
    for item in &it.items {
        let public = it.trait_.is_some();
        match item {
            ImplItem::Fn(f) if public || matches!(f.vis, Visibility::Public(_)) => {
                lines.push(format!("{header} has {}{}", said(&f.attrs), text(&f.sig)));
            }
            ImplItem::Const(c) if public || matches!(c.vis, Visibility::Public(_)) => {
                let mut c = c.clone();
                c.attrs.retain(kept);
                lines.push(format!("{header} has {}", text(&c)));
            }
            ImplItem::Type(t) if public || matches!(t.vis, Visibility::Public(_)) => {
                let mut t = t.clone();
                t.attrs.retain(kept);
                lines.push(format!("{header} has {}", text(&t)));
            }
            ImplItem::Fn(_) | ImplItem::Const(_) | ImplItem::Type(_) => {}
            other => panic!(
                "{header} holds {}, which the listing does not read",
                text(other)
            ),
        }
    }
    lines
}

/// Every impl among `items` but a test's. A module they hold is a module of its own in
/// [`modules`], so it is not walked here.
fn impls<'a>(items: &'a [Item], into: &mut Vec<&'a ItemImpl>) {
    for item in items {
        if let Item::Impl(it) = item
            && !is_test(&it.attrs)
        {
            into.push(it);
        }
    }
}

/// A macro this crate defines that writes `pub` writes what the listing does not see.
fn refuse_a_public_macro(items: &[Item], module: &str) {
    for item in items {
        if let Item::Macro(it) = item
            && it.ident.is_some()
            && writes_pub(it.mac.tokens.clone())
        {
            panic!("a macro of {module} writes pub, which the listing does not see");
        }
    }
}

/// Whether `tokens` hold `pub` anywhere, inside the groups they nest as well.
fn writes_pub(tokens: TokenStream) -> bool {
    tokens.into_iter().any(|token| match token {
        TokenTree::Ident(it) => it == "pub",
        TokenTree::Group(it) => writes_pub(it.stream()),
        _ => false,
    })
}

/// Every module of the crate but a test's, by its path from the crate's root, `lib.rs` as `crate`,
/// each with its items: the files `mod` declarations name, as rustc finds them, and the modules
/// written inline in them. A module put somewhere else with `#[path]` is refused.
fn modules(items: Vec<Item>, at: String, dir: &Path, into: &mut BTreeMap<String, Vec<Item>>) {
    for item in &items {
        let Item::Mod(it) = item else { continue };
        if is_test(&it.attrs) {
            continue;
        }
        assert!(
            !it.attrs.iter().any(|attr| attr.path().is_ident("path")),
            "{at}::{} is put where #[path] says, which the listing does not follow",
            it.ident
        );
        let name = it.ident.to_string();
        let inner = if at == "crate" {
            name.clone()
        } else {
            format!("{at}::{name}")
        };
        match &it.content {
            Some((_, items)) => modules(items.clone(), inner, &dir.join(&name), into),
            None => {
                let file = [
                    dir.join(format!("{name}.rs")),
                    dir.join(&name).join("mod.rs"),
                ]
                .into_iter()
                .find(|it| it.exists())
                .unwrap_or_else(|| panic!("no file holds module {inner}"));
                modules(parsed(&file).items, inner, &dir.join(&name), into);
            }
        }
    }
    into.insert(at, items);
}

fn surface() -> String {
    let src = crate_dir().join("src");
    let lib = parsed(&src.join("lib.rs"));
    let (names, mut lines) = exported(&lib);
    let mut every_module = BTreeMap::new();
    modules(lib.items, "crate".to_owned(), &src, &mut every_module);
    let mut found = BTreeSet::new();
    for (module, items) in &every_module {
        refuse_a_public_macro(items, module);
        for item in items {
            if let Some(name) = name(item)
                && names.get(&name) == Some(module)
            {
                let declared = declared(item, "crate");
                assert!(
                    !declared.is_empty(),
                    "{module} declares {name}, which lib.rs re-exports, as other than public"
                );
                lines.extend(declared);
                found.insert(name);
            }
        }
    }
    let missing: Vec<_> = names.keys().filter(|it| !found.contains(*it)).collect();
    assert!(
        missing.is_empty(),
        "lib.rs re-exports {missing:?}, which their modules do not declare where the listing reads"
    );
    let hidden = hidden(&every_module, &names);
    let mut every = Vec::new();
    for items in every_module.values() {
        impls(items, &mut every);
    }
    for it in every {
        lines.extend(implemented(it, &hidden));
    }
    lines.extend(dependencies());
    lines
        .into_iter()
        .map(|it| it.trim_end().to_owned() + "\n")
        .collect()
}

#[test]
fn the_surface_is_the_one_its_protocol_recorded() {
    let surface = surface();
    let record = crate_dir().join(format!("protocol/{PROTOCOL}.txt"));
    let recorded = fs::read_to_string(&record).unwrap_or_default();
    if surface != recorded {
        // Kept where it can be compared with the record, and copied over it once it is read.
        let written = crate_dir().join(format!("target/protocol-surface-{PROTOCOL}.txt"));
        fs::write(&written, &surface).unwrap();
        panic!(
            "the crate's surface is not the one protocol {PROTOCOL} recorded: a crate generated \
             against one of the two would build over the other. Move PROTOCOL and record \
             {written:?} as protocol/<n>.txt, leaving the records before it as they are"
        );
    }
}

/// A record is of a protocol this crate has been, up to the one it is, and nothing else is kept
/// beside the records: a record of a protocol it is not is one nothing holds to the code.
#[test]
fn no_record_is_of_a_protocol_this_has_not_been() {
    let stray: Vec<String> = fs::read_dir(crate_dir().join("protocol"))
        .unwrap()
        .map(|it| it.unwrap().file_name().to_string_lossy().into_owned())
        .filter(|name| {
            name.strip_suffix(".txt")
                .and_then(|n| n.parse::<u32>().ok())
                .is_none_or(|n| !(1..=PROTOCOL).contains(&n) || format!("{n}.txt") != *name)
        })
        .collect();
    assert!(
        stray.is_empty(),
        "kept beside the records of protocols up to {PROTOCOL}: {stray:?}"
    );
}
