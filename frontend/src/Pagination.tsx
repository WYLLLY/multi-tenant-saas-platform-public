export function PageControls({
  page,
  hasNext,
  onPage,
  label,
}: {
  page: number;
  hasNext: boolean;
  onPage: (value: number) => void;
  label?: string;
}) {
  return (
    <nav
      className="pagination"
      aria-label={label ? `${label} pagination` : "Pagination"}
    >
      <button
        aria-label={label ? `Previous ${label}` : undefined}
        disabled={page === 0}
        onClick={() => onPage(page - 1)}
      >
        Previous
      </button>
      <span>Page {page + 1}</span>
      <button
        aria-label={label ? `Next ${label}` : undefined}
        disabled={!hasNext}
        onClick={() => onPage(page + 1)}
      >
        Next
      </button>
    </nav>
  );
}
