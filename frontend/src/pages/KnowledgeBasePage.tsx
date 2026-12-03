import React, { useState, useEffect } from 'react';
import { kbApi } from '../api/kbApi';
import { helpdeskApi } from '../api/helpdeskApi';
import { useAuth } from '../context/AuthContext';
import { KnowledgeBaseArticle, TicketCategory } from '../types';
import { Modal } from '../components/Modal';
import { ConfirmModal } from '../components/ConfirmModal';
import { Alert } from '../components/Alert';
import { formatDate } from '../utils/dateFormat';
import { BookOpen, Search, Plus, ThumbsUp, Eye, Pencil, Trash2 } from 'lucide-react';

export const KnowledgeBasePage: React.FC = () => {
  const { hasAnyRole, hasRole } = useAuth();
  const canAuthor = hasAnyRole(['SUPPORT_AGENT', 'HR_ADMIN']);
  const canDelete = hasRole('HR_ADMIN');

  const [articles, setArticles] = useState<KnowledgeBaseArticle[]>([]);
  const [categories, setCategories] = useState<TicketCategory[]>([]);
  const [searchQuery, setSearchQuery] = useState('');
  const [selectedCategoryId, setSelectedCategoryId] = useState('');
  const [isLoading, setIsLoading] = useState(true);
  const [pageBanner, setPageBanner] = useState<{ type: 'success' | 'error'; message: string } | null>(null);

  // Article viewer state
  const [viewingArticle, setViewingArticle] = useState<KnowledgeBaseArticle | null>(null);
  const [votedIds, setVotedIds] = useState<Set<string>>(new Set());

  // Authoring modal state
  const [editorOpen, setEditorOpen] = useState(false);
  const [editingArticle, setEditingArticle] = useState<KnowledgeBaseArticle | null>(null);
  const [editorForm, setEditorForm] = useState({
    title: '',
    content: '',
    categoryId: '',
    tags: '',
    isPublished: true,
  });
  const [isSaving, setIsSaving] = useState(false);

  // Delete confirmation
  const [deleteTarget, setDeleteTarget] = useState<KnowledgeBaseArticle | null>(null);
  const [isDeleting, setIsDeleting] = useState(false);

  const loadData = async (query = searchQuery, categoryId = selectedCategoryId) => {
    setIsLoading(true);
    try {
      const [articlesRes, catsRes] = await Promise.all([
        kbApi.getArticles(query.trim() || undefined, categoryId || undefined),
        categories.length > 0 ? Promise.resolve(categories) : helpdeskApi.getCategories().catch(() => []),
      ]);
      setArticles(articlesRes);
      if (Array.isArray(catsRes) && catsRes.length > 0) {
        setCategories(catsRes);
      }
    } catch (err: any) {
      setPageBanner({
        type: 'error',
        message: err.response?.data?.message || 'Failed to load knowledge base articles.',
      });
    } finally {
      setIsLoading(false);
    }
  };

  useEffect(() => {
    loadData('', '');
  }, []);

  const handleFilterSubmit = (e: React.FormEvent) => {
    e.preventDefault();
    loadData(searchQuery, selectedCategoryId);
  };

  const handleOpenArticle = async (article: KnowledgeBaseArticle) => {
    setViewingArticle(article);
    try {
      const fresh = await kbApi.getArticleById(article.id, true);
      setViewingArticle(fresh);
      setArticles((prev) => prev.map((a) => (a.id === fresh.id ? fresh : a)));
    } catch {
      // Keep local preview if increment call fails
    }
  };

  const handleVoteHelpful = async (articleId: string) => {
    if (votedIds.has(articleId)) return;
    try {
      const updated = await kbApi.voteHelpful(articleId);
      setVotedIds((prev) => new Set(prev).add(articleId));
      setViewingArticle(updated);
      setArticles((prev) => prev.map((a) => (a.id === updated.id ? updated : a)));
    } catch (err: any) {
      setPageBanner({
        type: 'error',
        message: err.response?.data?.message || 'Could not record helpful vote.',
      });
    }
  };

  const openCreateModal = () => {
    setEditingArticle(null);
    setEditorForm({
      title: '',
      content: '',
      categoryId: categories[0]?.id || '',
      tags: '',
      isPublished: true,
    });
    setEditorOpen(true);
  };

  const openEditModal = (article: KnowledgeBaseArticle) => {
    setEditingArticle(article);
    setEditorForm({
      title: article.title,
      content: article.content,
      categoryId: article.categoryId || '',
      tags: article.tags || '',
      isPublished: article.isPublished,
    });
    setEditorOpen(true);
  };

  const handleSaveArticle = async (e: React.FormEvent) => {
    e.preventDefault();
    setIsSaving(true);
    try {
      const payload = {
        title: editorForm.title.trim(),
        content: editorForm.content.trim(),
        categoryId: editorForm.categoryId || undefined,
        tags: editorForm.tags.trim() || undefined,
        isPublished: editorForm.isPublished,
      };
      if (editingArticle) {
        await kbApi.updateArticle(editingArticle.id, payload);
        setPageBanner({ type: 'success', message: `Article "${payload.title}" updated.` });
      } else {
        await kbApi.createArticle(payload);
        setPageBanner({ type: 'success', message: `Article "${payload.title}" published to Knowledge Base.` });
      }
      setEditorOpen(false);
      await loadData(searchQuery, selectedCategoryId);
    } catch (err: any) {
      setPageBanner({
        type: 'error',
        message: err.response?.data?.message || 'Failed to save article.',
      });
    } finally {
      setIsSaving(false);
    }
  };

  const handleConfirmDelete = async () => {
    if (!deleteTarget) return;
    setIsDeleting(true);
    try {
      await kbApi.deleteArticle(deleteTarget.id);
      setPageBanner({ type: 'success', message: `Article "${deleteTarget.title}" deleted.` });
      if (viewingArticle?.id === deleteTarget.id) {
        setViewingArticle(null);
      }
      setDeleteTarget(null);
      await loadData(searchQuery, selectedCategoryId);
    } catch (err: any) {
      setPageBanner({
        type: 'error',
        message: err.response?.data?.message || 'Failed to delete article.',
      });
    } finally {
      setIsDeleting(false);
    }
  };

  return (
    <div className="max-w-7xl mx-auto px-3 sm:px-6 lg:px-8 py-6 sm:py-8 space-y-6 min-w-0">
      <div className="flex flex-col sm:flex-row sm:items-center justify-between gap-4">
        <div>
          <h1 className="text-2xl sm:text-3xl font-bold text-[#0d2836] tracking-tight flex items-center gap-2.5">
            <BookOpen className="h-6 w-6 text-[#0e4a5c]" />
            <span>Knowledge Base</span>
          </h1>
          <p className="text-sm text-slate-600 mt-1">
            Self-service guides, IT troubleshooting steps, and HR policy answers.
          </p>
        </div>

        {canAuthor && (
          <button
            type="button"
            onClick={openCreateModal}
            className="inline-flex items-center gap-2 px-4 py-2 bg-[#0e4a5c] hover:bg-[#083543] text-white rounded-lg text-sm font-semibold transition shadow-xs cursor-pointer"
          >
            <Plus className="h-4 w-4" />
            <span>New Article</span>
          </button>
        )}
      </div>

      {pageBanner && (
        <Alert
          type={pageBanner.type}
          message={pageBanner.message}
          onClose={() => setPageBanner(null)}
        />
      )}

      {/* Search & Category Filter */}
      <form
        onSubmit={handleFilterSubmit}
        className="bg-white rounded-xl border border-teal-100 p-4 shadow-2xs flex flex-col sm:flex-row items-stretch sm:items-center gap-3"
      >
        <div className="relative flex-1">
          <Search className="w-4 h-4 text-slate-400 absolute left-3 top-1/2 -translate-y-1/2 pointer-events-none" />
          <input
            type="text"
            aria-label="Search knowledge base articles"
            value={searchQuery}
            onChange={(e) => setSearchQuery(e.target.value)}
            placeholder="Search guides, VPN setup, leave policies, payroll..."
            className="w-full pl-9 pr-3 py-2 border border-teal-200 rounded-lg text-xs text-slate-900 bg-white focus:outline-hidden focus:ring-1 focus:ring-[#0e4a5c]"
          />
        </div>

        <select
          aria-label="Filter articles by category"
          value={selectedCategoryId}
          onChange={(e) => {
            const val = e.target.value;
            setSelectedCategoryId(val);
            loadData(searchQuery, val);
          }}
          className="px-3 py-2 border border-teal-200 rounded-lg text-xs text-slate-900 bg-white focus:outline-hidden focus:ring-1 focus:ring-[#0e4a5c]"
        >
          <option value="">All Categories</option>
          {categories.map((cat) => (
            <option key={cat.id} value={cat.id}>
              {cat.name}
            </option>
          ))}
        </select>

        <button
          type="submit"
          className="px-4 py-2 bg-[#0e4a5c] hover:bg-[#083543] text-white rounded-lg text-xs font-semibold transition cursor-pointer"
        >
          Search
        </button>
      </form>

      {/* Articles Grid */}
      {isLoading ? (
        <div className="grid grid-cols-1 md:grid-cols-2 lg:grid-cols-3 gap-4">
          {[1, 2, 3].map((i) => (
            <div key={i} className="h-44 rounded-xl bg-white border border-teal-100 animate-pulse p-5" />
          ))}
        </div>
      ) : articles.length === 0 ? (
        <div className="bg-white rounded-xl border border-teal-100 p-12 text-center text-slate-500 text-sm">
          No knowledge base articles match your search.
        </div>
      ) : (
        <div className="grid grid-cols-1 md:grid-cols-2 lg:grid-cols-3 gap-4">
          {articles.map((article) => (
            <div
              key={article.id}
              className="bg-white rounded-xl border border-teal-100 p-5 shadow-2xs flex flex-col justify-between gap-4 hover:border-teal-300 transition"
            >
              <div className="space-y-2">
                <div className="flex flex-wrap items-center justify-between gap-2">
                  <span className="px-2 py-0.5 rounded-md bg-[#e3f4f1] text-[#0e4a5c] border border-teal-200 text-xs font-semibold">
                    {article.categoryName || article.category || 'General'}
                  </span>
                  {!article.isPublished && (
                    <span className="px-2 py-0.5 rounded-md bg-amber-50 text-amber-800 border border-amber-200 text-xs font-semibold">
                      Draft
                    </span>
                  )}
                </div>

                <button
                  type="button"
                  onClick={() => handleOpenArticle(article)}
                  className="text-left block w-full group cursor-pointer"
                >
                  <h2 className="text-sm font-bold text-[#0d2836] group-hover:text-[#0e4a5c] transition line-clamp-2">
                    {article.title}
                  </h2>
                </button>

                <p className="text-xs text-slate-600 line-clamp-3 whitespace-pre-line">
                  {article.content}
                </p>
              </div>

              <div className="pt-3 border-t border-teal-50 flex flex-wrap items-center justify-between gap-2 text-xs text-slate-500">
                <div className="flex items-center gap-3">
                  <span className="inline-flex items-center gap-1">
                    <Eye className="h-3.5 w-3.5" />
                    {article.viewCount}
                  </span>
                  <span className="inline-flex items-center gap-1">
                    <ThumbsUp className="h-3.5 w-3.5" />
                    {article.helpfulCount ?? article.helpfulVotes ?? 0}
                  </span>
                </div>

                <div className="flex items-center gap-2">
                  <button
                    type="button"
                    onClick={() => handleOpenArticle(article)}
                    className="text-xs font-semibold text-[#0e4a5c] hover:underline cursor-pointer"
                  >
                    Read
                  </button>
                  {canAuthor && (
                    <button
                      type="button"
                      onClick={() => openEditModal(article)}
                      aria-label={`Edit ${article.title}`}
                      className="p-1 text-slate-500 hover:text-[#0e4a5c] cursor-pointer"
                    >
                      <Pencil className="h-3.5 w-3.5" />
                    </button>
                  )}
                  {canDelete && (
                    <button
                      type="button"
                      onClick={() => setDeleteTarget(article)}
                      aria-label={`Delete ${article.title}`}
                      className="p-1 text-slate-500 hover:text-rose-600 cursor-pointer"
                    >
                      <Trash2 className="h-3.5 w-3.5" />
                    </button>
                  )}
                </div>
              </div>
            </div>
          ))}
        </div>
      )}

      {/* Read Article Modal */}
      {viewingArticle && (
        <Modal
          isOpen={Boolean(viewingArticle)}
          onClose={() => setViewingArticle(null)}
          title={viewingArticle.title}
          maxWidth="lg"
        >
          <div className="space-y-4">
            <div className="flex flex-wrap items-center justify-between gap-2 text-xs text-slate-500 border-b border-teal-100 pb-3">
              <div className="flex flex-wrap items-center gap-2">
                <span className="px-2 py-0.5 rounded bg-[#e3f4f1] text-[#0e4a5c] font-semibold">
                  {viewingArticle.categoryName || viewingArticle.category || 'General'}
                </span>
                {viewingArticle.tags && (
                  <span className="text-xs text-slate-500">Tags: {viewingArticle.tags}</span>
                )}
              </div>
              <span>Updated {formatDate(viewingArticle.updatedAt || viewingArticle.createdAt)}</span>
            </div>

            <div className="text-sm text-slate-800 whitespace-pre-wrap leading-relaxed max-h-[55vh] overflow-y-auto pr-1">
              {viewingArticle.content}
            </div>

            <div className="pt-3 border-t border-teal-100 flex flex-wrap items-center justify-between gap-3">
              <button
                type="button"
                disabled={votedIds.has(viewingArticle.id)}
                onClick={() => handleVoteHelpful(viewingArticle.id)}
                className="inline-flex items-center gap-1.5 px-3 py-1.5 rounded-lg border border-teal-200 bg-[#fafcfb] hover:bg-[#e3f4f1] text-xs font-semibold text-[#0e4a5c] disabled:opacity-60 transition cursor-pointer"
              >
                <ThumbsUp className="h-3.5 w-3.5" />
                <span>
                  {votedIds.has(viewingArticle.id) ? 'Marked Helpful' : 'Was this helpful?'} ({viewingArticle.helpfulCount ?? viewingArticle.helpfulVotes ?? 0})
                </span>
              </button>

              <button
                type="button"
                onClick={() => setViewingArticle(null)}
                className="px-4 py-1.5 bg-[#0e4a5c] hover:bg-[#083543] text-white rounded-lg text-xs font-semibold cursor-pointer"
              >
                Close
              </button>
            </div>
          </div>
        </Modal>
      )}

      {/* Create / Edit Article Modal */}
      <Modal
        isOpen={editorOpen}
        onClose={() => !isSaving && setEditorOpen(false)}
        title={editingArticle ? 'Edit Knowledge Base Article' : 'New Knowledge Base Article'}
        maxWidth="lg"
      >
        <form onSubmit={handleSaveArticle} className="space-y-4">
          <div>
            <label htmlFor="kb-title-input" className="block text-xs font-semibold text-slate-900 mb-1">
              Title <span className="text-rose-500">*</span>
            </label>
            <input
              id="kb-title-input"
              type="text"
              required
              value={editorForm.title}
              onChange={(e) => setEditorForm({ ...editorForm, title: e.target.value })}
              placeholder="e.g., How to configure corporate VPN on macOS"
              className="block w-full px-3 py-2 border border-teal-200 rounded-lg text-xs bg-white text-slate-950"
            />
          </div>

          <div className="grid grid-cols-1 sm:grid-cols-2 gap-4">
            <div>
              <label htmlFor="kb-category-select" className="block text-xs font-semibold text-slate-900 mb-1">
                Category
              </label>
              <select
                id="kb-category-select"
                value={editorForm.categoryId}
                onChange={(e) => setEditorForm({ ...editorForm, categoryId: e.target.value })}
                className="block w-full px-3 py-2 border border-teal-200 rounded-lg text-xs bg-white text-slate-950"
              >
                <option value="">General</option>
                {categories.map((cat) => (
                  <option key={cat.id} value={cat.id}>
                    {cat.name}
                  </option>
                ))}
              </select>
            </div>

            <div>
              <label htmlFor="kb-tags-input" className="block text-xs font-semibold text-slate-900 mb-1">
                Tags (comma separated)
              </label>
              <input
                id="kb-tags-input"
                type="text"
                value={editorForm.tags}
                onChange={(e) => setEditorForm({ ...editorForm, tags: e.target.value })}
                placeholder="vpn, network, onboarding"
                className="block w-full px-3 py-2 border border-teal-200 rounded-lg text-xs bg-white text-slate-950"
              />
            </div>
          </div>

          <div>
            <label htmlFor="kb-content-input" className="block text-xs font-semibold text-slate-900 mb-1">
              Article Content <span className="text-rose-500">*</span>
            </label>
            <textarea
              id="kb-content-input"
              rows={8}
              required
              value={editorForm.content}
              onChange={(e) => setEditorForm({ ...editorForm, content: e.target.value })}
              placeholder="Step-by-step troubleshooting instructions or policy guidelines..."
              className="block w-full px-3 py-2 border border-teal-200 rounded-lg text-xs bg-white text-slate-950"
            />
          </div>

          <label className="flex items-center gap-2 text-xs text-slate-800 cursor-pointer">
            <input
              type="checkbox"
              checked={editorForm.isPublished}
              onChange={(e) => setEditorForm({ ...editorForm, isPublished: e.target.checked })}
              className="h-4 w-4 rounded border-teal-300 text-[#0e4a5c]"
            />
            <span className="font-semibold">Publish immediately to all staff</span>
          </label>

          <div className="pt-3 border-t border-teal-100 flex justify-end gap-2">
            <button
              type="button"
              disabled={isSaving}
              onClick={() => setEditorOpen(false)}
              className="px-3 py-1.5 border border-teal-200 rounded-lg text-xs font-medium text-slate-700 hover:bg-slate-50 cursor-pointer"
            >
              Cancel
            </button>
            <button
              type="submit"
              disabled={isSaving}
              className="px-4 py-1.5 bg-[#0e4a5c] hover:bg-[#083543] text-white rounded-lg text-xs font-semibold disabled:opacity-50 cursor-pointer"
            >
              {isSaving ? 'Saving...' : editingArticle ? 'Save Changes' : 'Publish Article'}
            </button>
          </div>
        </form>
      </Modal>

      <ConfirmModal
        isOpen={Boolean(deleteTarget)}
        onClose={() => !isDeleting && setDeleteTarget(null)}
        onConfirm={handleConfirmDelete}
        title="Delete Knowledge Base Article"
        message={`Are you sure you want to permanently delete "${deleteTarget?.title}"?`}
        variant="danger"
        confirmLabel="Delete Article"
        cancelLabel="Cancel"
        isLoading={isDeleting}
      />
    </div>
  );
};
