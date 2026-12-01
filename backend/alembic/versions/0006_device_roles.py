"""device roles: device_tokens/device_pairings.role and root_folder_id

Revision ID: 0006
Revises: 0005
Create Date: 2026-12-01
"""
from alembic import op
import sqlalchemy as sa

revision = "0006"
down_revision = "0005"
branch_labels = None
depends_on = None

_TABLES = ("device_tokens", "device_pairings")


def upgrade() -> None:
    for table in _TABLES:
        op.add_column(table, sa.Column("role", sa.String(8), nullable=False, server_default="family"))
        op.add_column(
            table,
            sa.Column(
                "root_folder_id",
                sa.BigInteger(),
                sa.ForeignKey("folders.id", ondelete="CASCADE", name=f"fk_{table}_root_folder_id"),
                nullable=True,
            ),
        )
        op.create_check_constraint(f"ck_{table}_role", table, "role IN ('family', 'guest')")
        op.create_check_constraint(
            f"ck_{table}_guest_root", table, "role = 'family' OR root_folder_id IS NOT NULL"
        )


def downgrade() -> None:
    for table in reversed(_TABLES):
        op.drop_constraint(f"ck_{table}_guest_root", table, type_="check")
        op.drop_constraint(f"ck_{table}_role", table, type_="check")
        op.drop_constraint(f"fk_{table}_root_folder_id", table, type_="foreignkey")
        op.drop_column(table, "root_folder_id")
        op.drop_column(table, "role")
