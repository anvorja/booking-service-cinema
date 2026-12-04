"""purchases.idempotency_key: reintentar una compra no la repite

Revision ID: e1f2a3b4c5d6
Revises: d9e3f4a5b6c7
Create Date: 2026-12-04

"""
from typing import Sequence, Union

from alembic import op

revision: str = 'e1f2a3b4c5d6'
down_revision: Union[str, Sequence[str], None] = 'd9e3f4a5b6c7'
branch_labels: Union[str, Sequence[str], None] = None
depends_on: Union[str, Sequence[str], None] = None


def upgrade() -> None:
    # IF NOT EXISTS: en una base nueva, create_all ya lo creó.
    op.execute("ALTER TABLE purchases ADD COLUMN IF NOT EXISTS idempotency_key varchar(64)")
    op.execute("CREATE UNIQUE INDEX IF NOT EXISTS ux_purchases_idempotency_key ON purchases (user_id, idempotency_key)")


def downgrade() -> None:
    op.execute("DROP INDEX IF EXISTS ux_purchases_idempotency_key")
    op.execute("ALTER TABLE purchases DROP COLUMN IF EXISTS idempotency_key")
