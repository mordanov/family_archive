"""uploads.on_conflict

Revision ID: 0004
Revises: 0003
Create Date: 2026-12-01
"""
from alembic import op
import sqlalchemy as sa

revision = "0004"
down_revision = "0003"
branch_labels = None
depends_on = None


def upgrade() -> None:
    op.add_column("uploads", sa.Column("on_conflict", sa.String(16), nullable=False, server_default="replace"))


def downgrade() -> None:
    op.drop_column("uploads", "on_conflict")
