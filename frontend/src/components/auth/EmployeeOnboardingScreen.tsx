import React, { useEffect, useState } from 'react';
import {
  AlertCircle,
  CheckCircle2,
  Clock,
  LogOut,
  ShieldCheck,
  RefreshCw,
  XCircle,
  FileText,
} from 'lucide-react';
import {
  AccessRequestDto,
  AccessRequestHistoryDto,
  AdProfile,
  Branch,
  BusinessSegment,
  OrganizationalUnit,
} from '../../types';
import { cimsApi } from '../../api/cimsApi';
import {
  UserFormFields,
  buildNormalizedUserPayload,
  validateUserFormFields,
} from '../admin/UserFormFields';

interface EmployeeOnboardingScreenProps {
  initialAdProfile?: AdProfile | null;
  initialAccessRequest?: AccessRequestDto | null;
  onLogout: () => Promise<void>;
}

export const EmployeeOnboardingScreen: React.FC<EmployeeOnboardingScreenProps> = ({
  initialAdProfile,
  initialAccessRequest,
  onLogout,
}) => {
  const [loading, setLoading] = useState(true);
  const [submitting, setSubmitting] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [successMsg, setSuccessMsg] = useState<string | null>(null);

  const [adProfile, setAdProfile] = useState<AdProfile | null>(initialAdProfile || null);
  const [accessRequest, setAccessRequest] = useState<AccessRequestDto | null>(initialAccessRequest || null);
  const [history, setHistory] = useState<AccessRequestHistoryDto[]>([]);

  const [branches, setBranches] = useState<Branch[]>([]);
  const [districts, setDistricts] = useState<OrganizationalUnit[]>([]);
  const [orgUnits, setOrgUnits] = useState<OrganizationalUnit[]>([]);
  const [segments, setSegments] = useState<BusinessSegment[]>([]);

  const [formState, setFormState] = useState<any>({
    username: initialAdProfile?.username || '',
    name: initialAdProfile?.fullName || '',
    fullName: initialAdProfile?.fullName || '',
    email: initialAdProfile?.email || '',
    phone: initialAdProfile?.phone || '',
    role: 'RO',
    branch: '',
    district: '',
    processingCenter: '',
    segment: 'Corporate Banking',
    segmentIds: ['Corporate Banking'],
    bankingType: 'ALL',
  });
  const [justification, setJustification] = useState('');
  const [editingReturned, setEditingReturned] = useState(false);
  const [initializedFromServer, setInitializedFromServer] = useState(false);
  const [approverPreview, setApproverPreview] = useState<{
    ready: boolean;
    hasApprover: boolean;
    approvalTier?: string;
    requiredApproverRole?: string;
    requiredApproverLabel?: string;
    assignedApproverUserId?: string | null;
    assignedApproverName?: string | null;
    eligibleApprovers?: Array<{ id: string; username: string; fullName: string; role: string }>;
    routingWarning?: string | null;
  } | null>(null);
  const [previewLoading, setPreviewLoading] = useState(false);

  const loadOnboardingData = async (preserveEdits = false) => {
    setLoading(true);
    setError(null);
    try {
      const [meRes, refRes] = await Promise.all([
        cimsApi.getOnboardingMe(),
        cimsApi.getOnboardingReferenceData(),
      ]);

      const prof: AdProfile | null = meRes?.adProfile || initialAdProfile || null;
      const latestReq: AccessRequestDto | null = meRes?.accessRequest || null;
      const prefill = meRes?.prefillSuggestions || {};
      const loadedBranches: Branch[] = Array.isArray(refRes?.branches) ? refRes.branches : [];
      const loadedDistricts: OrganizationalUnit[] = Array.isArray(refRes?.districts) ? refRes.districts : [];
      const loadedOrgUnits: OrganizationalUnit[] = Array.isArray(refRes?.orgUnits) ? refRes.orgUnits : [];
      const loadedSegments: BusinessSegment[] = Array.isArray(refRes?.segments) ? refRes.segments : [];

      setAdProfile(prof);
      setAccessRequest(latestReq);
      setHistory(Array.isArray(meRes?.history) ? meRes.history : []);
      setBranches(loadedBranches);
      setDistricts(loadedDistricts);
      setOrgUnits(loadedOrgUnits);
      setSegments(loadedSegments);

      // Populate form ONCE on initial load (or from existing RETURNED request) so manual employee edits are never overwritten
      if (!preserveEdits && !initializedFromServer) {
        if (latestReq && ['PENDING_APPROVAL', 'RETURNED', 'REJECTED'].includes(latestReq.status)) {
          setFormState({
            username: prof?.username || latestReq.adUsername,
            name: prof?.fullName || latestReq.fullName,
            fullName: prof?.fullName || latestReq.fullName,
            email: prof?.email || latestReq.email || '',
            phone: latestReq.phone || prof?.phone || '',
            role: latestReq.requestedRole || 'RO',
            branch: latestReq.requestedBranch || (loadedBranches[0]?.name || ''),
            branchId: latestReq.requestedBranchId || undefined,
            district: latestReq.requestedDistrict || '',
            districtId: latestReq.requestedDistrictId || undefined,
            processingCenter: latestReq.requestedProcessingCenter || '',
            segment: latestReq.requestedSegment || (loadedSegments[0]?.name || 'Corporate Banking'),
            segmentIds: latestReq.requestedSegmentIds
              ? latestReq.requestedSegmentIds.split(',').map((s) => s.trim()).filter(Boolean)
              : [latestReq.requestedSegment || 'Corporate Banking'],
            bankingType: latestReq.requestedBankingType || 'ALL',
          });
          setJustification(latestReq.justification || '');
          setEditingReturned(latestReq.status === 'RETURNED');
        } else {
          const defaultBranch = prefill.branch || loadedBranches.find((b) => b.type !== 'DistrictOffice')?.name || '';
          const defaultSeg = loadedSegments.find((s) => !s.name.toUpperCase().includes('IFB'))?.name || 'Corporate Banking';
          setFormState({
            username: prof?.username || '',
            name: prof?.fullName || '',
            fullName: prof?.fullName || '',
            email: prof?.email || '',
            phone: prof?.phone || '',
            role: prefill.role || 'RO',
            branch: defaultBranch,
            branchId: prefill.branchId || undefined,
            district: prefill.district || '',
            districtId: prefill.districtId || undefined,
            processingCenter: prefill.processingCenter || '',
            segment: defaultSeg,
            segmentIds: [defaultSeg],
            bankingType: 'ALL',
          });
        }
        setInitializedFromServer(true);
      }
    } catch (e: any) {
      setError(e?.message || 'Unable to load onboarding session details.');
    } finally {
      setLoading(false);
    }
  };

  useEffect(() => {
    loadOnboardingData(false);
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, []);

  const handleSubmit = async (e: React.FormEvent) => {
    e.preventDefault();
    setError(null);
    setSuccessMsg(null);

    const validationError = validateUserFormFields(formState, 'ONBOARDING', justification);
    if (validationError) {
      setError(validationError);
      return;
    }

    const normalized = buildNormalizedUserPayload(
      formState,
      branches,
      districts.map((d) => ({ ...d, districtName: d.name })),
      orgUnits,
      segments,
      'ONBOARDING'
    );

    setSubmitting(true);
    try {
      const res = await cimsApi.submitOnboardingAccessRequest({
        ...normalized,
        justification: justification.trim(),
      });
      setAccessRequest(res.accessRequest);
      setHistory(Array.isArray(res.history) ? res.history : []);
      setEditingReturned(false);
      setSuccessMsg(`Access request ${res.accessRequest?.requestNumber || ''} submitted successfully and routed for approval.`);
    } catch (err: any) {
      setError(err?.message || 'Failed to submit access request.');
    } finally {
      setSubmitting(false);
    }
  };

  const handleCancel = async () => {
    if (!accessRequest) return;
    setSubmitting(true);
    setError(null);
    try {
      const res = await cimsApi.cancelOnboardingAccessRequest(accessRequest.id, 'Cancelled by applicant');
      setAccessRequest(res.accessRequest);
      setEditingReturned(true);
      await loadOnboardingData(true);
    } catch (err: any) {
      setError(err?.message || 'Unable to cancel access request.');
    } finally {
      setSubmitting(false);
    }
  };

  const showForm =
    !accessRequest ||
    accessRequest.status === 'REJECTED' ||
    accessRequest.status === 'CANCELLED' ||
    (accessRequest.status === 'RETURNED' && editingReturned);

  useEffect(() => {
    if (loading || !showForm || !formState?.role) {
      return;
    }
    let cancelled = false;
    const timer = window.setTimeout(async () => {
      setPreviewLoading(true);
      try {
        const normalized = buildNormalizedUserPayload(
          formState,
          branches,
          districts.map((d) => ({ ...d, districtName: d.name })),
          orgUnits,
          segments,
          'ONBOARDING'
        );
        const res = await cimsApi.previewOnboardingApprover(normalized);
        if (!cancelled) {
          setApproverPreview(res);
        }
      } catch {
        if (!cancelled) {
          setApproverPreview(null);
        }
      } finally {
        if (!cancelled) {
          setPreviewLoading(false);
        }
      }
    }, 200);
    return () => {
      cancelled = true;
      window.clearTimeout(timer);
    };
  }, [
    loading,
    showForm,
    formState.role,
    formState.branch,
    formState.branchId,
    formState.district,
    formState.districtId,
    formState.processingCenter,
    formState.segment,
    formState.bankingType,
    branches,
    districts,
    orgUnits,
    segments,
  ]);

  return (
    <div className="min-h-screen bg-[#EFF5FB] flex flex-col">
      {/* Top Banner */}
      <header className="h-14 bg-[#00205B] text-white px-6 flex items-center justify-between shadow-sm">
        <div className="flex items-center gap-3">
          <div className="w-8 h-8 rounded-lg bg-white p-1 flex items-center justify-center">
            <img src="/dashen-logo.png" alt="Dashen Bank" className="w-full h-full object-contain" />
          </div>
          <div>
            <div className="text-xs font-extrabold tracking-wider uppercase">DASHEN BANK — CBAIMS</div>
            <div className="text-[10px] text-amber-300 font-semibold">Active Directory First-Time Onboarding &amp; Access Request</div>
          </div>
        </div>
        <div className="flex items-center gap-4 text-xs">
          {adProfile && (
            <div className="hidden sm:block text-right">
              <div className="font-bold">{adProfile.fullName}</div>
              <div className="text-[10px] text-blue-200">{adProfile.username}{adProfile.employeeId ? ` • ID ${adProfile.employeeId}` : ''}</div>
            </div>
          )}
          <button
            type="button"
            onClick={() => onLogout()}
            className="flex items-center gap-1.5 px-3 py-1.5 rounded-lg bg-white/10 hover:bg-white/20 font-semibold transition-colors cursor-pointer"
          >
            <LogOut className="w-3.5 h-3.5" />
            <span>Sign Out</span>
          </button>
        </div>
      </header>

      <main className="flex-1 max-w-4xl w-full mx-auto p-6 space-y-5">
        <div className="bg-blue-50 border border-blue-200 rounded-xl p-4 flex items-start gap-3 text-xs text-blue-900">
          <ShieldCheck className="w-5 h-5 text-blue-700 shrink-0 mt-0.5" />
          <div>
            <div className="font-bold text-sm text-[#00205B]">Active Directory Identity Verified — CBAIMS Access Approval Required</div>
            <p className="mt-1 text-blue-800">
              Your corporate Active Directory credentials were verified, but you do not yet have an active CBAIMS profile.
              Select your organizational unit, job role, and segment below. Normal CBAIMS modules remain restricted until the designated manager, Director, or System Administrator approves your request.
            </p>
            {(adProfile?.department || adProfile?.title) && (
              <p className="mt-1.5 text-[11px] text-slate-600">
                Directory Attributes Detected — Department: <strong>{adProfile.department || 'Not set in AD'}</strong> • Title: <strong>{adProfile.title || 'Not set in AD'}</strong> (review and correct below if needed)
              </p>
            )}
          </div>
        </div>

        {error && (
          <div className="p-3 bg-red-50 border border-red-200 text-red-700 text-xs rounded-lg flex items-start gap-2">
            <AlertCircle className="w-4 h-4 shrink-0 mt-0.5" />
            <span>{error}</span>
          </div>
        )}

        {successMsg && (
          <div className="p-3 bg-emerald-50 border border-emerald-200 text-emerald-800 text-xs rounded-lg flex items-start gap-2">
            <CheckCircle2 className="w-4 h-4 shrink-0 mt-0.5" />
            <span>{successMsg}</span>
          </div>
        )}

        {/* Current Request Status Card */}
        {accessRequest && (
          <div className="bg-white rounded-xl border border-slate-200 shadow-xs p-5 space-y-4">
            <div className="flex flex-wrap items-center justify-between gap-3 border-b border-slate-100 pb-3">
              <div>
                <div className="text-[11px] text-slate-500 font-semibold uppercase tracking-wide">Latest Access Request</div>
                <div className="text-base font-extrabold text-[#00205B] flex items-center gap-2 mt-0.5">
                  <span>{accessRequest.requestNumber}</span>
                  <span className={`px-2.5 py-0.5 rounded-full text-[11px] font-bold ${
                    accessRequest.status === 'PENDING_APPROVAL' ? 'bg-amber-100 text-amber-800'
                      : accessRequest.status === 'RETURNED' ? 'bg-blue-100 text-blue-800'
                      : accessRequest.status === 'REJECTED' ? 'bg-red-100 text-red-800'
                      : 'bg-slate-100 text-slate-700'
                  }`}>
                    {accessRequest.status}
                  </span>
                </div>
              </div>
              <div className="flex items-center gap-2">
                <button
                  type="button"
                  onClick={() => loadOnboardingData(true)}
                  className="btn-secondary text-xs py-1.5 px-3 flex items-center gap-1.5"
                >
                  <RefreshCw className={`w-3.5 h-3.5 ${loading ? 'animate-spin' : ''}`} />
                  Refresh Status
                </button>
                {accessRequest.status === 'RETURNED' && !editingReturned && (
                  <button
                    type="button"
                    onClick={() => setEditingReturned(true)}
                    className="btn-primary text-xs py-1.5 px-3"
                  >
                    Edit &amp; Resubmit
                  </button>
                )}
                {(accessRequest.status === 'PENDING_APPROVAL' || accessRequest.status === 'RETURNED') && (
                  <button
                    type="button"
                    disabled={submitting}
                    onClick={handleCancel}
                    className="px-3 py-1.5 text-xs font-semibold text-red-700 bg-red-50 hover:bg-red-100 border border-red-200 rounded-lg cursor-pointer"
                  >
                    Cancel Request
                  </button>
                )}
              </div>
            </div>

            <div className="grid grid-cols-2 sm:grid-cols-4 gap-3 text-xs">
              <div>
                <div className="text-slate-500">Requested Role</div>
                <div className="font-bold text-[#00205B]">{accessRequest.requestedRole}</div>
              </div>
              <div>
                <div className="text-slate-500">Branch / Center / Sector</div>
                <div className="font-semibold text-slate-800">
                  {accessRequest.requestedProcessingCenter && accessRequest.requestedBranch === 'Head Office'
                    ? accessRequest.requestedProcessingCenter
                    : (accessRequest.requestedBranch || 'Head Office')}
                </div>
              </div>
              <div>
                <div className="text-slate-500">Required Approver Role</div>
                <div className="font-semibold text-slate-800">
                  {accessRequest.approvalTier} ({accessRequest.requiredApproverRole})
                </div>
              </div>
              <div>
                <div className="text-slate-500">Assigned Approver(s)</div>
                <div className={`font-semibold ${accessRequest.assignedApproverName ? 'text-emerald-800' : 'text-amber-700'}`}>
                  {accessRequest.assignedApproverName || `No active ${accessRequest.requiredApproverRole} assigned`}
                </div>
              </div>
            </div>

            {accessRequest.routingWarning && (
              <div className="p-2.5 bg-amber-50 border border-amber-200 text-amber-800 rounded text-xs flex items-start gap-2">
                <Clock className="w-4 h-4 shrink-0 mt-0.5" />
                <span>{accessRequest.routingWarning}</span>
              </div>
            )}

            {accessRequest.decisionComments && (
              <div className="p-3 bg-slate-50 border border-slate-200 rounded text-xs">
                <div className="font-bold text-slate-700 flex items-center gap-1.5">
                  {accessRequest.status === 'REJECTED' ? <XCircle className="w-3.5 h-3.5 text-red-600" /> : <FileText className="w-3.5 h-3.5 text-blue-600" />}
                  Decision / Reviewer Remarks ({accessRequest.decisionBy || 'Approver'})
                </div>
                <p className="mt-1 text-slate-600">{accessRequest.decisionComments}</p>
              </div>
            )}

            {history.length > 0 && (
              <div className="pt-2 border-t border-slate-100">
                <div className="text-[11px] font-bold text-slate-600 uppercase mb-2">Request History</div>
                <div className="space-y-1.5">
                  {history.map((h) => (
                    <div key={h.id} className="text-[11px] flex items-center justify-between bg-slate-50 px-2.5 py-1.5 rounded">
                      <span>
                        <strong className="text-[#00205B]">{h.action}</strong> by {h.actorId}
                        {h.comments ? ` — ${h.comments}` : ''}
                      </span>
                      <span className="text-slate-400 font-mono">{String(h.createdAt).slice(0, 19).replace('T', ' ')}</span>
                    </div>
                  ))}
                </div>
              </div>
            )}
          </div>
        )}

        {/* Access Request Form (Exact Admin User Form Reuse) */}
        {showForm && (
          <form onSubmit={handleSubmit} className="bg-white rounded-xl border border-slate-200 shadow-xs p-6 space-y-5">
            <div className="border-b border-slate-100 pb-3">
              <h2 className="text-base font-bold text-[#00205B]">
                {accessRequest?.status === 'RETURNED' ? 'Update & Resubmit Access Request' : 'Submit CBAIMS Access Request'}
              </h2>
              <p className="text-xs text-slate-500 mt-0.5">
                Identity fields are locked from Active Directory. Confirm your role, branch/sector, and segment details before submitting.
              </p>
            </div>

            {loading ? (
              <div className="py-8 text-center text-xs text-slate-500">Loading organizational directory...</div>
            ) : (
              <>
                <UserFormFields
                  mode="ONBOARDING"
                  value={formState}
                  onChange={setFormState}
                  branches={branches}
                  districts={districts.map((d) => ({ ...d, districtName: d.name }))}
                  orgUnits={orgUnits}
                  segments={segments}
                  justification={justification}
                  onJustificationChange={setJustification}
                />

                {/* Automatic Approver Preview */}
                <div
                  className={`p-3.5 rounded-lg border text-xs flex items-start gap-2.5 ${
                    approverPreview?.hasApprover
                      ? 'bg-emerald-50 border-emerald-200 text-emerald-900'
                      : 'bg-amber-50 border-amber-200 text-amber-900'
                  }`}
                >
                  {approverPreview?.hasApprover ? (
                    <CheckCircle2 className="w-4 h-4 text-emerald-700 shrink-0 mt-0.5" />
                  ) : (
                    <Clock className="w-4 h-4 text-amber-700 shrink-0 mt-0.5" />
                  )}
                  <div className="flex-1 min-w-0">
                    <div className="font-bold">
                      {previewLoading
                        ? 'Determining required approver...'
                        : approverPreview?.requiredApproverLabel
                          ? `Approval Route: ${approverPreview.requiredApproverLabel}`
                          : 'Approval Route Preview'}
                    </div>
                    {!previewLoading && approverPreview?.hasApprover && (
                      <div className="mt-0.5">
                        Approver{approverPreview.eligibleApprovers && approverPreview.eligibleApprovers.length > 1 ? 's' : ''}:{' '}
                        <strong>{approverPreview.assignedApproverName}</strong>
                      </div>
                    )}
                    {!previewLoading && approverPreview && !approverPreview.hasApprover && approverPreview.routingWarning && (
                      <div className="mt-0.5">{approverPreview.routingWarning}</div>
                    )}
                  </div>
                </div>

                <div className="flex justify-end gap-3 pt-4 border-t border-slate-100">
                  <button
                    type="button"
                    onClick={() => onLogout()}
                    className="btn-secondary text-xs"
                    disabled={submitting}
                  >
                    Sign Out
                  </button>
                  <button
                    type="submit"
                    disabled={submitting}
                    className="btn-primary text-xs px-5"
                  >
                    {submitting ? 'Submitting...' : 'Submit Access Request'}
                  </button>
                </div>
              </>
            )}
          </form>
        )}
      </main>
    </div>
  );
};
