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
//! The surface is listed from the source, read as Rust: every item `lib.rs` declares public or
//! re-exports, as its module declares it, and every `impl` of one of those types or traits,
//! wherever it is. A listing that missed an item would pass a change to it, so what it cannot read
//! it refuses to list: a name re-exported that its module does not declare where the listing looks,
//! and a macro that writes `pub`.

use proc_macro2::{TokenStream, TokenTree};
use quote::ToTokens;
use souther_binding_runtime::PROTOCOL;
use std::collections::{BTreeMap, BTreeSet};
use std::fs;
use std::path::{Path, PathBuf};
use syn::{
    Attribute, Fields, ImplItem, Item, ItemImpl, TraitItem, Type, UseTree, Visibility,
    WherePredicate, punctuated::Punctuated, token::Comma,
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

/// Of `attrs`, the ones that say something of the surface: a derive, `non_exhaustive` and `repr`.
/// A doc comment, a lint and an inline hint do not.
fn said(attrs: &[Attribute]) -> String {
    attrs
        .iter()
        .filter(|it| {
            let path = it.path();
            path.is_ident("derive") || path.is_ident("non_exhaustive") || path.is_ident("repr")
        })
        .map(|it| text(it) + " ")
        .collect()
}

fn is_test(attrs: &[Attribute]) -> bool {
    attrs
        .iter()
        .any(|it| it.path().is_ident("cfg") && text(&it.meta).contains("test"))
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
            it.attrs.retain(|_| false);
            vec![format!("{of} = {}", text(&it))]
        }
        Item::Static(it) if matches!(it.vis, Visibility::Public(_)) => {
            let mut it = it.clone();
            it.attrs.retain(|_| false);
            vec![format!("{of} = {}", text(&it))]
        }
        Item::Type(it) if matches!(it.vis, Visibility::Public(_)) => {
            let mut it = it.clone();
            it.attrs.retain(|_| false);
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
                variant.attrs.retain(|_| false);
                for field in variant.fields.iter_mut() {
                    field.attrs.retain(|_| false);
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
                        c.attrs.retain(|_| false);
                        format!("{of}::{}", text(&c))
                    }
                    TraitItem::Type(t) => {
                        let mut t = t.clone();
                        t.attrs.retain(|_| false);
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

/// The name a type is of: its path's last segment, through references, or none for any other type.
fn head(ty: &Type) -> Option<String> {
    match ty {
        Type::Path(it) => it.path.segments.last().map(|it| it.ident.to_string()),
        Type::Reference(it) => head(&it.elem),
        _ => None,
    }
}

/// The lines of `it` where it is an impl of a type or a trait in `names`: its header, and what it
/// makes public, which for an impl of a trait is all of it.
fn implemented(it: &ItemImpl, names: &BTreeMap<String, String>) -> Vec<String> {
    let of_trait = it
        .trait_
        .as_ref()
        .and_then(|(path, _)| path.segments.last())
        .map(|it| it.ident.to_string());
    let reached = head(&it.self_ty).is_some_and(|it| names.contains_key(&it))
        || of_trait.as_ref().is_some_and(|it| names.contains_key(it));
    if !reached {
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
                c.attrs.retain(|_| false);
                lines.push(format!("{header} has {}", text(&c)));
            }
            ImplItem::Type(t) if public || matches!(t.vis, Visibility::Public(_)) => {
                let mut t = t.clone();
                t.attrs.retain(|_| false);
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

/// Every impl in `items` and the modules they hold, but for a test's.
fn impls<'a>(items: &'a [Item], into: &mut Vec<&'a ItemImpl>) {
    for item in items {
        match item {
            Item::Impl(it) if !is_test(&it.attrs) => into.push(it),
            Item::Mod(it) if !is_test(&it.attrs) => {
                if let Some((_, items)) = &it.content {
                    impls(items, into);
                }
            }
            _ => {}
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

fn surface() -> String {
    let src = crate_dir().join("src");
    let lib = parsed(&src.join("lib.rs"));
    let (names, mut lines) = exported(&lib);
    refuse_a_public_macro(&lib.items, "lib.rs");
    let modules: BTreeSet<&String> = names.values().collect();
    let mut found = BTreeSet::new();
    let files: Vec<(String, syn::File)> = modules
        .iter()
        .map(|module| ((*module).clone(), parsed(&src.join(format!("{module}.rs")))))
        .collect();
    for (module, file) in &files {
        refuse_a_public_macro(&file.items, module);
        for item in &file.items {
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
    let mut every = Vec::new();
    impls(&lib.items, &mut every);
    for (_, file) in &files {
        impls(&file.items, &mut every);
    }
    for it in every {
        lines.extend(implemented(it, &names));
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
