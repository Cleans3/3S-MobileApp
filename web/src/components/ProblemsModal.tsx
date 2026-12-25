import { Modal } from './Modal';

export function ProblemsModal({ problems, onClose }: { problems: string[]; onClose: () => void }) {
  return (
    <Modal title="Chưa thể tạo phiếu mượn" onClose={onClose}>
      <ProblemList problems={problems} />
      <div className="dialog-actions">
        <button type="button" className="btn btn-primary" onClick={onClose}>
          Đóng
        </button>
      </div>
    </Modal>
  );
}

export function ProblemList({ problems }: { problems: string[] }) {
  if (problems.length === 0) return null;
  return (
    <ul className="banner banner-error problem-list" role="alert">
      {problems.map((problem, i) => (
        <li key={i}>{problem}</li>
      ))}
    </ul>
  );
}
