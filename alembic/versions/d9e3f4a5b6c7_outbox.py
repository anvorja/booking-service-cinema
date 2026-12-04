"""booking_outbox: eventos pendientes de publicar en Kafka

Revision ID: d9e3f4a5b6c7
Revises: c8d2e3f4a5b6
Create Date: 2026-12-03

"""
from typing import Sequence, Union

from alembic import op

revision: str = 'd9e3f4a5b6c7'
down_revision: Union[str, Sequence[str], None] = 'c8d2e3f4a5b6'
branch_labels: Union[str, Sequence[str], None] = None
depends_on: Union[str, Sequence[str], None] = None


def upgrade() -> None:
    # IF NOT EXISTS: el servicio llama a create_all antes de migrar.
    op.execute("""
        CREATE TABLE IF NOT EXISTS booking_outbox (
            id bigserial PRIMARY KEY,
            topic varchar(120) NOT NULL,
            payload json NOT NULL,
            created_at timestamptz NOT NULL DEFAULT now(),
            published_at timestamptz
        )
    """)
    op.execute("CREATE INDEX IF NOT EXISTS ix_booking_outbox_pending ON booking_outbox (id) WHERE published_at IS NULL")


def downgrade() -> None:
    op.execute("DROP TABLE IF EXISTS booking_outbox")
