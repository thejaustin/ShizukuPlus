# AICore+ hierarchy output

`plus aicore dump` emits the active accessibility window as UTF-8 XML. Nodes
include screen `bounds` (`[left,top][right,bottom]`), `package`, `editable`, and
`visible-to-user`, alongside the existing attributes. Attribute values are XML
escaped. The root remains a `<node>`; invisible nodes are not discarded.

## Large windows

The original AIDL `String getWindowHierarchy()` remains unchanged for existing
clients. Its response is still subject to Android's shared Binder transaction
buffer limit (normally 1 MiB), so it is unsuitable for large browser trees.

The manager CLI prefers an optional streaming transaction on the existing
AICore binder, which the server forwards to the accessibility bridge. Only a
`ParcelFileDescriptor` crosses each Binder hop; the complete XML travels over
a reliable pipe. No temporary files, compression markers, or truncated trees
are involved. The writer runs on a separate thread so a hierarchy larger than
the pipe capacity cannot block the transaction that returns its read end.

The wire contract is defined by `WindowHierarchyStream` in `:common`:

- Transaction code: `0x00484945` ("HIE"), outside the current AIDL method range.
- Interface token: `af.shizuku.common.IWindowHierarchyStream`.
- No arguments. Reply: normal Binder exception header, then presence `int`,
  then the parcelled `ParcelFileDescriptor` when present.
- `transact()` returning false means unsupported. The CLI then uses the legacy
  String method; the server similarly supports an older accessibility bridge.
- Streaming keeps every check the String method makes: the app's per-call
  AICorePlus scope, the server's `ai_core_master` / `native_window_crawler`
  gates, the "Personal data & device control" developer option (the tree holds
  on-screen text), and the accessibility service's `ai_core_experimental` gate.
  When any of them is off the stream is empty, like the String method's `""`.

This optional transaction avoids renumbering methods or changing the separately
versioned API submodule. External clients can adopt the same contract; existing
String clients do not automatically gain support for large responses.

## Device regression check

On Samsung Galaxy S25 / Android 17, open a browser document with enough controls
to exceed 1 MiB as a UTF-16 Binder String. Confirm the old method fails, then run
`plus aicore dump` with the updated manager **and restarted server**. Parse the
complete XML, count nodes, and verify a unique final control and its bounds.
Also check a small window, Unicode text input, and disabled feature gates.
