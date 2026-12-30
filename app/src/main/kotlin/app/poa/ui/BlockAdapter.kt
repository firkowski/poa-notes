package app.poa.ui

import android.text.method.LinkMovementMethod
import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.core.view.isVisible
import androidx.core.view.updateLayoutParams
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import app.poa.core.Block
import app.poa.core.BlockType
import app.poa.databinding.ItemBlockBinding
import app.poa.databinding.ItemCodeBinding
import app.poa.databinding.ItemRuleBinding

/** The reading view: one row per Markdown block, with tasks that can be ticked. */
class BlockAdapter(
    private val styler: RichTextStyler,
    private val textSize: Float,
    private val onToggle: (Block) -> Unit,
) : ListAdapter<Block, RecyclerView.ViewHolder>(Diff) {

    private class Text(val binding: ItemBlockBinding) : RecyclerView.ViewHolder(binding.root)
    private class Code(val binding: ItemCodeBinding) : RecyclerView.ViewHolder(binding.root)
    private class Rule(binding: ItemRuleBinding) : RecyclerView.ViewHolder(binding.root)

    override fun getItemViewType(position: Int) = when (getItem(position).type) {
        BlockType.CODE, BlockType.TABLE -> 1
        BlockType.RULE -> 2
        else -> 0
    }

    override fun onCreateViewHolder(parent: ViewGroup, type: Int): RecyclerView.ViewHolder {
        val inflater = LayoutInflater.from(parent.context)
        return when (type) {
            1 -> Code(ItemCodeBinding.inflate(inflater, parent, false))
            2 -> Rule(ItemRuleBinding.inflate(inflater, parent, false))
            else -> Text(ItemBlockBinding.inflate(inflater, parent, false))
        }
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        val block = getItem(position)
        when (holder) {
            is Text -> bind(holder.binding, block)
            is Code -> {
                holder.binding.text.textSize = textSize * 0.9f
                holder.binding.text.text = styler.style(block)
                holder.binding.root.scrollX = 0
            }
        }
    }

    private fun bind(binding: ItemBlockBinding, block: Block) = with(binding) {
        val density = root.resources.displayMetrics.density
        val depth = when (block.type) {
            BlockType.HEADING, BlockType.PARAGRAPH -> 0
            BlockType.QUOTE -> block.level - 1
            else -> block.level
        }
        content.updateLayoutParams<ViewGroup.MarginLayoutParams> {
            marginStart = (depth * 20 * density).toInt()
        }
        text.textSize = textSize
        text.text = styler.style(block)
        text.movementMethod = LinkMovementMethod.getInstance()
        text.alpha = if (block.type == BlockType.TASK && block.checked) 0.5f else 1f
        marker.isVisible = block.type == BlockType.BULLET || block.type == BlockType.ORDERED
        marker.textSize = textSize
        marker.text = block.marker
        check.isVisible = block.type == BlockType.TASK
        check.setOnCheckedChangeListener(null)
        check.isChecked = block.checked
        check.contentDescription = block.content.text
        check.setOnCheckedChangeListener { _, _ -> onToggle(block) }
        quoteBar.isVisible = block.type == BlockType.QUOTE
    }

    private object Diff : DiffUtil.ItemCallback<Block>() {
        override fun areItemsTheSame(a: Block, b: Block) = a.line == b.line && a.type == b.type
        override fun areContentsTheSame(a: Block, b: Block) = a == b
    }
}
