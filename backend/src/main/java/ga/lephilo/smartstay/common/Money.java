package ga.lephilo.smartstay.common;

/** FCFA amounts as the frontend's {@code fcfa()} shows them: {@code 139 990 FCFA}. */
public final class Money {

	private Money() {
	}

	public static String fcfa(long amount) {
		String digits = Long.toString(Math.abs(amount));
		StringBuilder out = new StringBuilder();
		for (int i = 0; i < digits.length(); i++) {
			if (i > 0 && (digits.length() - i) % 3 == 0) {
				out.append(' ');
			}
			out.append(digits.charAt(i));
		}
		return (amount < 0 ? "-" : "") + out + " FCFA";
	}
}
