import logging

_FORMAT = "%(asctime)s %(levelname)s %(name)s %(message)s"


def configure_logging(level: str) -> None:
    """Configure process-wide logging once.

    Privacy rule: never log request bodies, images, face crops, embeddings or per-person
    age estimates. Log identifiers and outcomes only.
    """
    logging.basicConfig(level=level, format=_FORMAT, force=True)
