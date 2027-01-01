import { ToastType } from '../components/common/Toast';
import { toUserFriendlyError } from './errorUtils';

export interface ConfirmOptions {
  title?: string;
  message: string;
  confirmLabel?: string;
  cancelLabel?: string;
  destructive?: boolean;
}

type ToastListener = (payload: { type: ToastType; title?: string; message: string; duration?: number }) => void;
type ConfirmListener = (options: ConfirmOptions, resolve: (accepted: boolean) => void) => void;

const toastListeners = new Set<ToastListener>();
let confirmListener: ConfirmListener | null = null;

export function registerToastListener(fn: ToastListener): () => void {
  toastListeners.add(fn);
  return () => {
    toastListeners.delete(fn);
  };
}

export function registerConfirmListener(fn: ConfirmListener | null): void {
  confirmListener = fn;
}

function inferToastType(message: string): ToastType {
  const lower = message.toLowerCase();
  if (
    lower.includes('✓') ||
    lower.includes('successfully') ||
    lower.includes('archived.') ||
    lower.includes('submitted for') ||
    lower.includes('updated!') ||
    lower.includes('saved.') ||
    lower.includes('created successfully') ||
    lower.includes('deleted successfully')
  ) {
    return 'success';
  }
  if (
    lower.includes('error') ||
    lower.includes('failed') ||
    lower.includes('violation') ||
    lower.includes('unable to') ||
    lower.includes('cannot ') ||
    lower.includes('invalid') ||
    lower.includes('denied') ||
    lower.includes('mandatory') ||
    lower.includes('required')
  ) {
    return 'error';
  }
  if (
    lower.includes('warning') ||
    lower.includes('please select') ||
    lower.includes('please enter') ||
    lower.includes('please review') ||
    lower.includes('read-only') ||
    lower.includes('already ') ||
    lower.includes('no ')
  ) {
    return 'warning';
  }
  return 'info';
}

/**
 * Non-blocking branded notification replacement for window.alert().
 * Falls back safely to console.warn if FeedbackHost is not yet mounted.
 */
export function showNotice(rawMessage: unknown, type?: ToastType, title?: string): void {
  const initialMessage = String(rawMessage ?? '').trim();
  if (!initialMessage) return;
  const resolvedType = type || inferToastType(initialMessage);
  const message = resolvedType === 'error' ? toUserFriendlyError(initialMessage) : initialMessage;
  if (toastListeners.size === 0) {
    console.info(`[${resolvedType.toUpperCase()}] ${message}`);
    return;
  }
  const duration = resolvedType === 'error' ? 7500 : resolvedType === 'warning' ? 6000 : 4500;
  toastListeners.forEach((fn) => fn({ type: resolvedType, title, message, duration }));
}

/**
 * Styled promise-based replacement for window.confirm().
 * Always resolves false if cancelled or dismissed via Escape/backdrop.
 */
export function confirmAction(input: string | ConfirmOptions): Promise<boolean> {
  const options: ConfirmOptions = typeof input === 'string'
    ? {
        title: 'Confirm Action',
        message: input,
        confirmLabel: 'Confirm',
        cancelLabel: 'Cancel',
        destructive: /delete|remove|archive|cannot be undone/i.test(input),
      }
    : input;
  if (!confirmListener) {
    return Promise.resolve(window.confirm(options.message));
  }
  return new Promise<boolean>((resolve) => {
    confirmListener?.(options, resolve);
  });
}
