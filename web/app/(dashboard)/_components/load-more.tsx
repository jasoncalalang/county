import ui from "../../ui.module.css";

/** The button under a list that has more rows than it shows. */
export function LoadMore({ more, loading, onClick }: { more: boolean; loading: boolean; onClick: () => void }) {
  if (!more) return null;
  return (
    <div className={ui.loadMore}>
      <button type="button" className={ui.secondary} disabled={loading} onClick={onClick}>
        Load more
      </button>
    </div>
  );
}
