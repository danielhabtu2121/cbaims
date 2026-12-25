import React, { useEffect, useRef } from 'react';
import { X } from 'lucide-react';

export type ModalSize = 'sm' | 'md' | 'lg' | 'xl' | '2xl' | '4xl' | 'full';

export interface ModalProps {
  isOpen: boolean;
  onClose: () => void;
  title?: React.ReactNode;
  subtitle?: React.ReactNode;
  headerActions?: React.ReactNode;
  children: React.ReactNode;
  footer?: React.ReactNode;
  size?: ModalSize;
  closeOnEsc?: boolean;
  closeOnBackdrop?: boolean;
  zIndexClass?: string;
  headerClassName?: string;
  bodyClassName?: string;
  ariaLabel?: string;
}

// Tracks open modal instances so Escape closes only the topmost dialog.
const openModalStack: symbol[] = [];

export const Modal: React.FC<ModalProps> = ({
  isOpen,
  onClose,
  title,
  subtitle,
  headerActions,
  children,
  footer,
  size = 'md',
  closeOnEsc = true,
  closeOnBackdrop = true,
  zIndexClass = 'z-50',
  headerClassName,
  bodyClassName,
  ariaLabel,
}) => {
  const modalIdRef = useRef<symbol>(Symbol('modal'));
  const onCloseRef = useRef(onClose);
  onCloseRef.current = onClose;

  useEffect(() => {
    if (!isOpen) return;
    const id = modalIdRef.current;
    openModalStack.push(id);
    const prevOverflow = document.body.style.overflow;
    document.body.style.overflow = 'hidden';

    const handleKeyDown = (e: KeyboardEvent) => {
      if (!closeOnEsc || e.key !== 'Escape') return;
      if (openModalStack[openModalStack.length - 1] === id) {
        e.stopPropagation();
        onCloseRef.current();
      }
    };

    window.addEventListener('keydown', handleKeyDown);
    return () => {
      window.removeEventListener('keydown', handleKeyDown);
      const idx = openModalStack.lastIndexOf(id);
      if (idx !== -1) openModalStack.splice(idx, 1);
      if (openModalStack.length === 0) {
        document.body.style.overflow = prevOverflow || '';
      }
    };
  }, [isOpen, closeOnEsc]);

  if (!isOpen) return null;

  const sizeClasses: Record<ModalSize, string> = {
    sm: 'max-w-md',
    md: 'max-w-lg',
    lg: 'max-w-2xl',
    xl: 'max-w-4xl',
    '2xl': 'max-w-5xl',
    '4xl': 'max-w-6xl',
    full: 'max-w-[95vw] h-[92vh]',
  };

  return (
    <div className={`fixed inset-0 ${zIndexClass} flex items-center justify-center p-4 sm:p-6 overflow-y-auto`}>
      {/* Backdrop */}
      <div
        className="fixed inset-0 bg-[#00205B]/55 backdrop-blur-xs transition-opacity duration-200 animate-fadeIn"
        onClick={closeOnBackdrop ? onClose : undefined}
        aria-hidden="true"
      />

      {/* Modal Dialog Card */}
      <div
        className={`relative w-full ${sizeClasses[size]} bg-white rounded-xl shadow-2xl border border-slate-200 overflow-hidden transform transition-all duration-200 z-10 flex flex-col max-h-[92vh]`}
        role="dialog"
        aria-modal="true"
        aria-label={ariaLabel}
      >
        {/* Header */}
        <div
          className={
            headerClassName ||
            'flex items-start justify-between gap-3 px-6 py-4 border-b border-slate-200 bg-slate-50/70 shrink-0'
          }
        >
          <div className="min-w-0 flex-1">
            {title && (
              <h2 className="text-base font-bold tracking-tight flex flex-wrap items-center gap-2">
                {title}
              </h2>
            )}
            {subtitle && <div className="text-xs mt-1">{subtitle}</div>}
          </div>

          <div className="flex items-center gap-2 shrink-0">
            {headerActions}
            <button
              type="button"
              onClick={onClose}
              className={
                headerClassName
                  ? 'text-slate-300 hover:text-white hover:bg-white/10 p-1.5 rounded-lg transition-colors focus:outline-none focus:ring-2 focus:ring-[#D48806] cursor-pointer'
                  : 'text-slate-400 hover:text-slate-700 hover:bg-slate-200/60 p-1.5 rounded-lg transition-colors focus:outline-none focus:ring-2 focus:ring-[#00205B] cursor-pointer'
              }
              aria-label="Close dialog"
            >
              <X className="w-5 h-5" />
            </button>
          </div>
        </div>

        {/* Content Body */}
        <div className={bodyClassName || 'p-6 overflow-y-auto custom-scrollbar flex-1 min-h-0'}>
          {children}
        </div>

        {/* Footer */}
        {footer && (
          <div className="px-6 py-3.5 border-t border-slate-200 bg-slate-50/50 flex flex-wrap items-center justify-end gap-2.5 rounded-b-xl shrink-0">
            {footer}
          </div>
        )}
      </div>
    </div>
  );
};
