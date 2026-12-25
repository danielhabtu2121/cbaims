import React, { useEffect, useState, useCallback } from 'react';
import { AlertTriangle } from 'lucide-react';
import { ToastContainer, ToastMessage } from './Toast';
import { Modal } from './Modal';
import {
  ConfirmOptions,
  registerConfirmListener,
  registerToastListener,
} from '../../utils/feedback';

interface PendingConfirm {
  options: ConfirmOptions;
  resolve: (accepted: boolean) => void;
}

/**
 * App-wide host rendering non-blocking Toast notifications and styled confirmation dialogs.
 * Mounted once inside App.tsx so showNotice() and confirmAction() work from any module.
 */
export const FeedbackHost: React.FC = () => {
  const [toasts, setToasts] = useState<ToastMessage[]>([]);
  const [pendingConfirm, setPendingConfirm] = useState<PendingConfirm | null>(null);

  const dismissToast = useCallback((id: string) => {
    setToasts((prev) => prev.filter((t) => t.id !== id));
  }, []);

  useEffect(() => {
    const unregisterToast = registerToastListener((payload) => {
      const id = `toast-${Date.now()}-${Math.random().toString(36).slice(2, 7)}`;
      setToasts((prev) => [...prev.slice(-4), { id, ...payload }]);
    });

    registerConfirmListener((options, resolve) => {
      setPendingConfirm({ options, resolve });
    });

    return () => {
      unregisterToast();
      registerConfirmListener(null);
    };
  }, []);

  const settleConfirm = (accepted: boolean) => {
    if (pendingConfirm) {
      const { resolve } = pendingConfirm;
      setPendingConfirm(null);
      resolve(accepted);
    }
  };

  return (
    <>
      <ToastContainer toasts={toasts} onDismiss={dismissToast} />
      <Modal
        isOpen={pendingConfirm !== null}
        onClose={() => settleConfirm(false)}
        size="sm"
        zIndexClass="z-[9998]"
        ariaLabel={pendingConfirm?.options.title || 'Confirm Action'}
        title={
          <span className="flex items-center gap-2 text-[#00205B]">
            <AlertTriangle
              className={`w-4 h-4 shrink-0 ${
                pendingConfirm?.options.destructive ? 'text-rose-600' : 'text-amber-600'
              }`}
            />
            <span>{pendingConfirm?.options.title || 'Confirm Action'}</span>
          </span>
        }
        footer={
          <>
            <button
              type="button"
              onClick={() => settleConfirm(false)}
              className="btn-secondary text-xs py-1.5 px-3.5"
            >
              {pendingConfirm?.options.cancelLabel || 'Cancel'}
            </button>
            <button
              type="button"
              onClick={() => settleConfirm(true)}
              className={`text-xs font-semibold py-1.5 px-3.5 rounded-lg transition-colors cursor-pointer ${
                pendingConfirm?.options.destructive
                  ? 'bg-rose-600 hover:bg-rose-700 text-white'
                  : 'bg-[#00205B] hover:bg-[#0E284E] text-white'
              }`}
            >
              {pendingConfirm?.options.confirmLabel || 'Confirm'}
            </button>
          </>
        }
      >
        <p className="text-xs text-slate-700 leading-relaxed whitespace-pre-line">
          {pendingConfirm?.options.message}
        </p>
      </Modal>
    </>
  );
};
