import { Modal } from '../ui';
import { Sidebar } from './Sidebar';

export function MobileNav({ open, onClose }: { open: boolean; onClose: () => void }) {
  return (
    <Modal open={open} onClose={onClose} title="Workspace navigation" drawer>
      <Sidebar onNavigate={onClose} />
    </Modal>
  );
}
