import React, { useEffect, useState } from 'react';
import { Check, Download, Eye, FileText, Loader2, RotateCw, ZoomIn, ZoomOut } from 'lucide-react';
import { authenticatedFetch } from '../../api/cimsApi';

export const SUPPORTED_ATTACHMENT_EXTENSIONS = ['pdf', 'png', 'jpg', 'jpeg', 'tiff'] as const;

export function documentPreviewKind(fileName?: string, mimeType?: string): 'pdf' | 'image' | 'unsupported' {
  const ext = (fileName || '').split('.').pop()?.toLowerCase() || '';
  const mime = (mimeType || '').toLowerCase();
  if (ext === 'pdf' || mime.includes('pdf')) return 'pdf';
  if (['png', 'jpg', 'jpeg'].includes(ext) || ['image/png', 'image/jpeg', 'image/jpg'].includes(mime)) {
    return 'image';
  }
  return 'unsupported';
}

export interface PendingDocumentAttachment {
  fileName: string;
  fileSize: number;
  fileContent: string;
  mimeType: string;
  requirementName?: string;
  documentId?: string;
}

interface DocumentAttachmentPreviewModalProps {
  attachment: PendingDocumentAttachment | null;
  onCancel: () => void;
  onConfirm?: () => void;
  confirmDisabled?: boolean;
  error?: string;
  confirmLabel?: string;
  subtitle?: string;
}

export const DocumentAttachmentPreviewModal: React.FC<DocumentAttachmentPreviewModalProps> = ({
  attachment,
  onCancel,
  onConfirm,
  confirmDisabled = false,
  error = '',
  confirmLabel = 'Confirm & Attach',
  subtitle,
}) => {
  const [resolvedUrl, setResolvedUrl] = useState<string>('');
  const [loadingRemote, setLoadingRemote] = useState<boolean>(false);
  const [remoteError, setRemoteError] = useState<string>('');
  const [zoom, setZoom] = useState<number>(1);
  const [rotation, setRotation] = useState<number>(0);

  useEffect(() => {
    setZoom(1);
    setRotation(0);
    if (!attachment) {
      setResolvedUrl('');
      setRemoteError('');
      return;
    }

    const raw = (attachment.fileContent || '').trim();
    if (raw) {
      setResolvedUrl(
        raw.startsWith('data:')
          ? raw
          : `data:${attachment.mimeType || 'application/octet-stream'};base64,${raw}`
      );
      setRemoteError('');
      setLoadingRemote(false);
      return;
    }

    if (!attachment.documentId) {
      setResolvedUrl('');
      setRemoteError('Document binary content is not available for preview.');
      setLoadingRemote(false);
      return;
    }

    let cancelled = false;
    let objectUrl = '';
    setLoadingRemote(true);
    setRemoteError('');

    authenticatedFetch(`/api/documents/${encodeURIComponent(attachment.documentId)}/content`)
      .then(async (res) => {
        if (!res.ok) {
          throw new Error(`HTTP ${res.status}`);
        }
        const blob = await res.blob();
        objectUrl = URL.createObjectURL(blob);
        if (!cancelled) {
          setResolvedUrl(objectUrl);
        }
      })
      .catch(() => {
        if (!cancelled) {
          setRemoteError('Unable to load stored document preview from DMS.');
        }
      })
      .finally(() => {
        if (!cancelled) {
          setLoadingRemote(false);
        }
      });

    return () => {
      cancelled = true;
      if (objectUrl) {
        URL.revokeObjectURL(objectUrl);
      }
    };
  }, [attachment]);

  if (!attachment) return null;

  const previewKind = documentPreviewKind(attachment.fileName, attachment.mimeType);
  const isConfirmMode = Boolean(onConfirm);

  return (
    <div className="fixed inset-0 bg-black/60 backdrop-blur-xs flex items-center justify-center z-[80] p-4">
      <div className="bg-white rounded-xl border border-slate-300 shadow-2xl max-w-3xl w-full p-5 space-y-4 text-xs">
        <div className="flex items-start justify-between border-b pb-3">
          <div className="flex items-center gap-2">
            <div className="p-1.5 bg-blue-100 rounded-lg text-[#00205B]">
              <Eye className="w-5 h-5" />
            </div>
            <div>
              <h4 className="font-bold text-slate-900 text-sm">
                {isConfirmMode ? 'Confirm Document Attachment' : 'Document Preview'}
              </h4>
              <p className="text-slate-500 text-[11px]">
                {subtitle || (
                  <>
                    {isConfirmMode ? 'Review the file for requirement:' : 'Previewing document:'}{' '}
                    <strong>{attachment.requirementName || attachment.fileName || 'Document'}</strong>
                  </>
                )}
              </p>
            </div>
          </div>
          <button
            type="button"
            onClick={onCancel}
            className="text-slate-400 hover:text-slate-600 font-bold"
          >
            ✕
          </button>
        </div>

        <div className="grid grid-cols-1 md:grid-cols-3 gap-3 text-[11px]">
          <div>
            <span className="text-slate-500">File:</span>{' '}
            <strong className="font-mono break-all">{attachment.fileName || 'Untitled'}</strong>
          </div>
          <div>
            <span className="text-slate-500">Size:</span>{' '}
            <strong>
              {attachment.fileSize > 0 ? `${(attachment.fileSize / 1024).toFixed(1)} KB` : 'Stored in DMS'}
            </strong>
          </div>
          <div>
            <span className="text-slate-500">Type:</span>{' '}
            <strong>{attachment.mimeType || 'Unknown'}</strong>
          </div>
        </div>

        <div className="bg-slate-50 border border-slate-200 rounded-lg p-3 min-h-64 flex flex-col gap-2 overflow-hidden">
          {resolvedUrl && !loadingRemote && !remoteError && (
            <div className="flex items-center justify-between gap-2 px-1 pb-1.5 border-b border-slate-200 text-[11px]">
              <div className="flex items-center gap-1.5">
                {previewKind === 'image' && (
                  <>
                    <button
                      type="button"
                      onClick={() => setZoom((z) => Math.max(0.5, Number((z - 0.25).toFixed(2))))}
                      className="px-2 py-1 border border-slate-300 rounded bg-white hover:bg-slate-100 text-slate-700 flex items-center gap-1"
                      title="Zoom Out"
                    >
                      <ZoomOut className="w-3 h-3" />
                    </button>
                    <span className="font-mono text-slate-600 px-1">{Math.round(zoom * 100)}%</span>
                    <button
                      type="button"
                      onClick={() => setZoom((z) => Math.min(2.5, Number((z + 0.25).toFixed(2))))}
                      className="px-2 py-1 border border-slate-300 rounded bg-white hover:bg-slate-100 text-slate-700 flex items-center gap-1"
                      title="Zoom In"
                    >
                      <ZoomIn className="w-3 h-3" />
                    </button>
                    <button
                      type="button"
                      onClick={() => setRotation((r) => (r + 90) % 360)}
                      className="px-2 py-1 border border-slate-300 rounded bg-white hover:bg-slate-100 text-slate-700 flex items-center gap-1"
                      title="Rotate 90°"
                    >
                      <RotateCw className="w-3 h-3" />
                      Rotate
                    </button>
                  </>
                )}
              </div>
              <a
                href={resolvedUrl}
                download={attachment.fileName}
                className="px-2.5 py-1 border border-slate-300 rounded bg-white hover:bg-slate-100 text-[#00205B] font-semibold flex items-center gap-1"
              >
                <Download className="w-3 h-3" />
                Download
              </a>
            </div>
          )}
          <div className="flex-1 flex items-center justify-center overflow-auto max-h-96">
            {loadingRemote ? (
              <div className="flex items-center gap-2 text-slate-600 font-medium py-12">
                <Loader2 className="w-4 h-4 animate-spin text-[#00205B]" />
                <span>Loading document preview...</span>
              </div>
            ) : remoteError ? (
              <div className="text-center text-slate-600 space-y-1 py-10">
                <FileText className="w-10 h-10 text-slate-400 mx-auto" />
                <p className="font-semibold">{remoteError}</p>
              </div>
            ) : previewKind === 'pdf' && resolvedUrl ? (
              <iframe
                src={resolvedUrl}
                title="Document preview"
                className="w-full h-80 rounded border border-slate-300 bg-white"
              />
            ) : previewKind === 'image' && resolvedUrl ? (
              <img
                src={resolvedUrl}
                alt="Document preview"
                style={{
                  transform: `scale(${zoom}) rotate(${rotation}deg)`,
                  transition: 'transform 0.15s ease-out',
                }}
                className="max-h-80 max-w-full object-contain rounded border border-slate-300 bg-white"
              />
            ) : (
              <div className="text-center text-slate-600 space-y-1 py-10">
                <FileText className="w-10 h-10 text-slate-400 mx-auto" />
                <p className="font-semibold">No in-browser preview for this file type</p>
                <p className="text-[11px]">
                  Accepted document files (including TIFF/DOC) can be verified from the details above before attaching.
                </p>
              </div>
            )}
          </div>
        </div>

        {error && (
          <div className="p-2.5 bg-red-50 border border-red-200 rounded text-red-800 text-[11px]">{error}</div>
        )}

        <div className="flex justify-end gap-2 pt-2 border-t border-slate-100">
          <button
            type="button"
            onClick={onCancel}
            className="px-3.5 py-1.5 border border-slate-300 rounded font-semibold text-slate-700 hover:bg-slate-50"
          >
            {isConfirmMode ? 'Cancel / Remove' : 'Close'}
          </button>
          {isConfirmMode && onConfirm && (
            <button
              type="button"
              onClick={onConfirm}
              disabled={confirmDisabled}
              className="px-4 py-1.5 bg-[#00205B] text-white rounded font-bold hover:bg-[#0E284E] shadow-xs flex items-center gap-1.5 disabled:opacity-60"
            >
              <Check className="w-3.5 h-3.5" />
              {confirmLabel}
            </button>
          )}
        </div>
      </div>
    </div>
  );
};

