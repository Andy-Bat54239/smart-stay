package ga.lephilo.smartstay.housekeeping;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import ga.lephilo.smartstay.audit.AuditCat;
import ga.lephilo.smartstay.audit.AuditService;
import ga.lephilo.smartstay.audit.AuditService.Text;
import ga.lephilo.smartstay.auth.CurrentUser;
import ga.lephilo.smartstay.auth.SessionUser;
import ga.lephilo.smartstay.common.ApiException;
import ga.lephilo.smartstay.events.Live;
import ga.lephilo.smartstay.events.Topic;

/** Lost & found: items found in rooms or common areas, kept until returned or thrown away. */
@Service
public class LostFoundService {

	/** Frontend {@code LostItem}. */
	public record LostDto(UUID id, Instant found, String room, String en, String fr, String by, LostStatus status) {

		static LostDto of(LostItem l) {
			return new LostDto(l.getId(), l.getFoundAt(), l.getPlace(), l.getEn(), l.getFr(), l.getByName(), l.getStatus());
		}
	}

	private final LostItemRepository items;
	private final AuditService audit;
	private final Live live;

	public LostFoundService(LostItemRepository items, AuditService audit, Live live) {
		this.items = items;
		this.audit = audit;
		this.live = live;
	}

	@Transactional(readOnly = true)
	public List<LostDto> list() {
		return items.findAllByOrderByFoundAtDesc().stream().map(LostDto::of).toList();
	}

	/** {@code fr} defaults to the English description (staff usually type one language). */
	@Transactional
	public LostDto log(String room, String en, String fr) {
		SessionUser me = CurrentUser.require();
		String desc = en.strip();
		LostItem l = items.save(new LostItem(room.strip(), desc, fr == null || fr.isBlank() ? desc : fr.strip(), me.id(), me.name()));
		audit.record(AuditCat.ROOM, "lost.log", l.getId().toString(),
				new Text("Lost & found: logged “" + desc + "” (" + l.getPlace() + ")", "Objets trouvés : « " + l.getFr() + " » enregistré (" + l.getPlace() + ")"),
				null);
		live.changed(Topic.LOST);
		return LostDto.of(l);
	}

	@Transactional
	public LostDto setStatus(UUID id, LostStatus status) {
		LostItem l = items.findById(id).orElseThrow(() -> ApiException.notFound("Lost item"));
		if (l.getStatus() == status) {
			return LostDto.of(l);
		}
		LostStatus before = l.getStatus();
		l.setStatus(status);
		audit.record(AuditCat.ROOM, "lost.status", l.getId().toString(),
				new Text("Lost & found: “" + l.getEn() + "” " + before.wire() + " → " + status.wire(),
						"Objets trouvés : « " + l.getFr() + " » " + before.wire() + " → " + status.wire()),
				null);
		live.changed(Topic.LOST);
		return LostDto.of(l);
	}
}
