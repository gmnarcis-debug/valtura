# Vaultora — Secure Document Manager (Phase 03-B)

**Product:** Vaultora (والتورا)  
**Application ID:** `red.line.vaultora`  
**Scope:** Encrypted Document Ingestion, Previews (PDF/TXT/CSV), Honest Office Handling, and Metadata Management

---

## 1. Supported Formats & Classification

`VaultMediaImportExportManager.classifyDocumentKind` classifies documents into:
- `PDF` (`.pdf`, `application/pdf`) — in-app page-by-page viewer via Android `PdfRenderer` + optional page-1 encrypted thumbnail and page count metadata.
- `TEXT` (`.txt`, `.md`, `.json`, `.log`, `text/*`) — in-app UTF-8 monospace preview (bounded to 1 MiB in RAM with explicit truncation notice for larger files).
- `CSV` (`.csv`, `text/csv`, `application/csv`) — in-app quote-aware CSV parser (`parseCsvRows`) rendering a scrollable 2D table (up to first 150 rows for responsive memory usage).
- `DOCX` / `XLSX` / `PPTX` / `OTHER` — stored fully encrypted with full metadata (`originalFileName`, `contentSizeBytes`, Jalali timestamp), integrity verification, controlled SAF Export, and explicit-warning ephemeral Share.

---

## 2. Ephemeral PDF Rendering Without Persistent Plaintext

Because Android's `PdfRenderer` requires a seekable `ParcelFileDescriptor` (`MODE_READ_ONLY`), `VaultMediaImportExportManager.openEphemeralPdfPreview` minimizes disk exposure via **POSIX unlink-while-open**:
1. Streams decrypted `.vltr` content to a random temporary file inside `cacheDir/vault_pdf_ephemeral/`.
2. Opens `ParcelFileDescriptor` (`MODE_READ_ONLY`).
3. **Immediately calls `tempFile.delete()`** (unlinking the directory entry while the open FD stays valid in kernel inode space for `PdfRenderer`).
4. On `PdfPreviewSession.close()` (viewer exit, session lock, or panic lock), closes `PdfRenderer`, closes `ParcelFileDescriptor` (freeing kernel inode storage immediately), and sweeps `cacheDir/vault_pdf_ephemeral/`.
5. Any crash leftovers are wiped in `VaultoraApplication.onCreate()` via `VaultServiceLocator.cleanupTransientArtifactsOnStartup`.

---

## 3. Honest Technical Limitation (Office Formats)

In strict compliance with Vaultora's 100% offline, zero-network (`INTERNET` removed), zero-bloat architecture, no proprietary or third-party offline Office rendering engine is bundled for `.docx`, `.xlsx`, or `.pptx`. Attempting to fake previews or rely on external cloud viewers would violate privacy guarantees. Instead, `SecureDocumentViewerDialog` clearly informs the user of this limitation and provides **controlled SAF Export** (`ACTION_CREATE_DOCUMENT`) and **explicit-warning ephemeral Share** (`FileProvider`) when external viewing is intentionally needed.
