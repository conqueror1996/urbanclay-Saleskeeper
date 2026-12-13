import re


def normalize(phone: str | None) -> str | None:
    """Indian mobile numbers: keep the last 10 digits (+91 98200 12345 -> 9820012345)."""
    if not phone:
        return None
    digits = re.sub(r"\D", "", phone)
    if len(digits) < 10:
        return digits or None
    return digits[-10:]
